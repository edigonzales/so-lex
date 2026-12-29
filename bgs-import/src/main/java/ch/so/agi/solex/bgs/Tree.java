package ch.so.agi.solex.bgs;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.*;
import java.util.stream.Collectors;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import static ch.so.agi.solex.bgs.Transfer.*;

final class Tree {
    private final Transfer data;
    private final Row source;
    private final Map<String,Integer> order=new HashMap<>();
    private final Map<String,Row> anchors=new LinkedHashMap<>();
    private Row root;

    Tree(Transfer data,Row source) { this.data=data; this.source=source; }

    private int next(Row parent) { return parent==null ? 1 : order.merge(parent.id(),1,Integer::sum); }

    private Row element(Row parent,String uid,String kind,String number,String title) {
        require(!uid.isBlank(),"Empty source key");
        int pos=next(parent);
        return data.add(STRUCT+"Gliederungselement",source.id()+"/"+uid)
            .field("Quellschluessel",uid).field("Art",kind).field("Nummer",number)
            .field("Titel",title).field("Position",pos)
            .field("Pfad",parent==null?"1":parent.get("Pfad")+"/"+pos)
            .ref("Quelle",source).ref("Elternteil",parent);
    }

    private void text(Row parent,Element fragment) {
        String content=fragment.text();
        Element table=fragment.selectFirst("table.enumeration_tabular");
        if (table!=null)
            content=table.select("tr").stream().map(row->row.select("th,td").stream()
                .map(Element::text).collect(Collectors.joining("\t"))).collect(Collectors.joining("\n"));
        content = content.trim();
        if (content.isBlank()) return;
        int pos=next(parent);
        var part=data.add(STRUCT+"Textabschnitt",parent.id()+"/"+pos+"/"+content).field("Position",pos)
            .field("Inhalt",content).ref("Element",parent);
        int start=0;
        for (Element a:fragment.select("a.footnote[href^=#]")) {
            String key=a.attr("href").substring(1);
            String mark=a.text();
            int index=content.indexOf(mark,start);
            require(!mark.isEmpty() && index>=0,"Unlocated footnote: "+key);
            start=index+mark.length();
            var place=data.add(STRUCT+"Fundstelle",part.id()+"/"+key)
                .field("Beginn",content.codePointCount(0,index))
                .field("EndeExklusiv",content.codePointCount(0,start)).field("Wortlaut",mark)
                .ref("Textquelle",part);
            require(anchors.putIfAbsent(key,place)==null,"Repeated footnote: "+key);
        }
    }

    private static Element html(JsonNode node,String path) {
        return Jsoup.parseBodyFragment(node.at(path).asText("")).body();
    }

    private void walk(Row parent,JsonNode node) {
        Element body=html(node,"/html_content/de");
        var label=body.select(".number").stream().filter(e -> !e.text().isBlank()).findFirst().orElse(null);
        String num=null;
        if (label!=null) {
            var copy=label.clone();
            copy.select("strong").remove();
            num=copy.text();
        }
        String title=body.select(".title_text").text();
        String kind=switch(node.get("type").asText()) {
            case "title" -> "Abschnitt";
            case "article" -> body.select(".article_symbol").text().contains("§")?"Paragraph":"Artikel";
            case "paragraph" -> "Absatz";
            case "enumeration" -> {
                require(num!=null && !num.isBlank(),"Missing list number "+node.get("uid"));
                yield num.matches("^[0-9].*")?"Ziffer":"Buchstabe";
            }
            case "table" -> "Tabelle";
            case "image" -> "Abbildung";
            default -> throw new IllegalArgumentException("Unexpected node "+node.path("uid"));
        };
        if (kind.equals("Abbildung")) title=body.select("img").attr("alt");
        Row el=element(parent,node.get("uid").asText(),kind,num,title);
        text(el,body);
        for (var child:node.path("children")) walk(el,child);
        text(el,html(node,"/html_content_post/de"));
    }

    void load(JsonNode content) {
        var doc=content.get("document");
        var contentRoot=doc.get("content");
        root=element(null,contentRoot.get("uid").asText(),"Dokument",null,null);
        text(root,html(doc,"/header/de"));
        text(root,html(contentRoot,"/html_content/de"));
        for (var child:contentRoot.get("children")) walk(root,child);
        text(root,html(contentRoot,"/html_content_post/de"));
        text(root,html(doc,"/footer/de"));
        for (Element note:html(content,"/footnotes/de").select("li")) {
            var link=note.selectFirst("a.footnote[id]");
            require(link!=null,"Missing footnote ID");
            var el=element(root,link.id(),"Fussnote",link.text(),null);
            Row place=anchors.remove(link.id());
            require(place!=null,"No anchor: "+link.id());
            place.ref("Fussnotentext",el);
            link.remove();
            text(el,note);
        }
        require(anchors.isEmpty(),"Missing notes: "+anchors.keySet());
    }

    Row annex(JsonNode node,String number,boolean repealed) {
        Row el=element(root,node.get("uid").asText(),"Anhang",number,node.at("/text/de").asText());
        if(repealed) el.field("Aufgehoben",true);
        text(el,html(node,"/html_content/de"));
        return el;
    }
}
