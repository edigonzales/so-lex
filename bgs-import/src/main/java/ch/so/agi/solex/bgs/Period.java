package ch.so.agi.solex.bgs;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.format.*;
import java.util.regex.Pattern;

record Period(LocalDate from, LocalDate until, String error) {
    private static final DateTimeFormatter DATE=DateTimeFormatter.ofPattern("dd.MM.uuuu")
        .withResolverStyle(ResolverStyle.STRICT);
    private static final Pattern DATES=Pattern.compile(
        "(?:Aktuelle |Zukünftige )?Version in Kraft (von|seit|ab): ([0-9.]+)(?: bis: ([0-9.]+))?(?: \\(Beschlussdatum: [^)]*\\))?");

    static Period parse(String label) {
        var m=DATES.matcher(label);
        if (!m.matches() || m.group(1).equals("von") && m.group(3)==null)
            return new Period(null,null,"unknown interval");
        try {
            LocalDate start=LocalDate.parse(m.group(2),DATE);
            LocalDate end=m.group(3)==null ? null : LocalDate.parse(m.group(3),DATE).plusDays(1);
            return new Period(start,end,end!=null && !start.isBefore(end) ? "reversed interval" : "");
        } catch (DateTimeException e) { return new Period(null,null,"invalid date"); }
    }
}
