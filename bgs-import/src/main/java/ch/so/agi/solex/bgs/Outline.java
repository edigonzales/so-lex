package ch.so.agi.solex.bgs;
import java.util.*;
import java.util.regex.Pattern;
import java.text.Normalizer;

/** Provisional paths within one PDF. No tree or legal metadata is consulted. */
final class Outline {
    private static final Pattern ARTICLE=Pattern.compile("^(§|Art\\.) *(\\d+[a-z]*)(?=[ .*…]|$)");
    private static final Pattern PARA=Pattern.compile("^(\\d+[a-z]*)(?= |\\*|…|$)");
    private static final Pattern LETTER=Pattern.compile("^([a-z](?:bis|ter|quater)?)\\)(?= |\\*|$)");
    private static final Pattern SUB=Pattern.compile("^(\\d+)[.)](?= |\\*|$)");
    private static final Pattern TITLE=Pattern.compile("^(\\d+(?:\\.\\d+)*(?:bis|ter)?\\.?|[A-Z]+\\.)(?= |\\*|$)");
    static String norm(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFC).replaceAll("(?U)\\s+", " ").strip();
    }

    record Part(String kind,String path,String section,List<Integer> rows) {}

    private final List<Part> parts=new ArrayList<>();
    private String section="", article="", para="", letter="";
    private int notesPage=-1;

    private void open(String kind,String path) {
        parts.add(new Part(kind,path,section,new ArrayList<>()));
    }

    static List<Part> read(NativePdf pdf) {
        var parts = read(pdf, Map.of());
        if (parts.stream().anyMatch(part -> part.kind.equals("article"))) return parts;
        var recovered = PdfHeadings.detect(pdf);
        return recovered.isEmpty() ? parts : read(pdf, recovered);
    }

    private static List<Part> read(NativePdf pdf, Map<Integer,String> recovered) {
        var draft=new Outline();
        for (int i=0;i<pdf.lines().size();i++) {
            var l=pdf.lines().get(i);
            String t=norm(l.text());
            if (t.matches("^\\*? ?Änderungstabelle.*")) break;
            draft.accept(l,t,i,recovered.get(i));
        }
        return draft.parts;
    }

    private NativePdf.Line previous;

    private boolean headingContinuation(NativePdf.Line line) {
        if (parts.isEmpty() || !parts.getLast().kind().equals("article")) return false;
        return previous.page()==line.page() && line.x()>previous.x()+12 && line.y()>previous.y()
            && line.y()-previous.y()<=14;
    }

    private void accept(NativePdf.Line l,String t,int index,String recovered) {
        if (t.isEmpty() || notesPage==l.page()) return;
        if (t.matches("_{4,}.*") || (l.size()<=5 && t.matches("\\d+\\).*"))) {
            notesPage=l.page();
            return;
        }
        if (t.matches("\\d+(\\.\\d+)*") && (l.y()<45 || l.y()>545)) return;
        var heading=TITLE.matcher(t);
        var provision=ARTICLE.matcher(t);
        var paragraph=PARA.matcher(t);
        var item=LETTER.matcher(t);
        var nested=SUB.matcher(t);
        String font=Objects.toString(l.font(),"");
        boolean italic=font.contains("Italic");
        boolean bold=font.contains("Bold") || font.contains("Black");
        if (recovered!=null && !recovered.startsWith("T:")) {
            article=recovered;
            para=letter="";
            open("recovered",article);
        } else if (!parts.isEmpty() && parts.getLast().kind().equals("recovered") &&
                   norm(previous.text()).matches("Artikel [0-9]+[a-z]*[.]?") &&
                   l.page()==previous.page() && bold && l.size()>previous.size()) {
            // Separate title line belongs to the preceding spelled-out article.
        } else if ((recovered!=null || l.size()>=9 || (l.size()>=8 && bold)) && heading.find()) {
            String label=heading.group(1);
            if (Character.isDigit(label.charAt(0))) section=label;
            else if (label.matches("[IVXLCDM]+\\.") && section.matches("[A-H](?:/.*)?"))
                section=section.substring(0,1)+"/"+label.substring(0,label.length()-1);
            else section=label.substring(0,label.length()-1);
            article=para=letter="";
            open("title","T:"+section);
        } else if (provision.find() && !headingContinuation(l) && l.size()>=8 && (italic || bold || l.text().matches("^(§|Art\\.) {2,}.*"))) {
            article=provision.group(1)+provision.group(2);
            para=letter="";
            open("article",article);
        } else if (!article.isEmpty() && l.size()<=6 && paragraph.find()) {
            para=article+"/"+paragraph.group(1);
            letter="";
            open("paragraph",para);
        } else if (!article.isEmpty() && !italic && item.find()) {
            letter=(para.isEmpty()?article:para)+"/"+item.group(1);
            open("letter",letter);
        } else if (!letter.isEmpty() && nested.find() && l.x()>58 && l.size()>=7) {
            open("sub",letter+"/"+nested.group(1));
        } else if (l.size()>=9 && !article.isEmpty()) {
            article=para=letter=section="";
            open("other","");
        }
        if (!parts.isEmpty()) parts.getLast().rows.add(index);
        previous=l;
    }
}
