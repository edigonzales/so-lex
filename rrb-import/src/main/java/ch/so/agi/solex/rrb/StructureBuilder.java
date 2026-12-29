package ch.so.agi.solex.rrb;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

final class StructureBuilder {
    private StructureBuilder() {
    }

    record Structure(List<Heading> nodes, List<String> issues) {}

    static Structure build(PdfExtractor.Profile profile) {
        var candidates = HeadingScanner.scan(profile.lines());
        return buildCandidates(new LayoutAnalyzer.Index(profile).extend(candidates));
    }

    private static Structure buildCandidates(List<HeadingScanner.Candidate> candidates) {
        List<Heading> nodes = new ArrayList<>();
        List<String> issues = new ArrayList<>();
        Map<String, Heading> byNumber = new HashMap<>();
        Set<String> fields = new HashSet<>();
        Map<String, Integer> lastChild = new HashMap<>();
        Deque<Heading> stack = new ArrayDeque<>();
        int lastTopLevel = 0;
        // A number in a quotation or an inset list may precede its real heading.
        Map<String, HeadingScanner.Candidate> preferred = new HashMap<>();
        for (var candidate : candidates) {
            if ("numeric".equals(candidate.numberKind()) && (candidate.number().contains(".") || candidate.titleLike())
                    && !candidate.dateLike() && !candidate.valueLike() && !candidate.title().isBlank()) {
                preferred.merge(candidate.number(), candidate,
                        (a, b) -> confidence(b) > confidence(a) ? b : a);
            }
        }
        for (HeadingScanner.Candidate candidate : candidates) {
            String number = candidate.number();
            if (preferred.getOrDefault(number, candidate) != candidate) {
                continue;
            }
            // Once considered, even a preferred candidate may fail the parent or sequence
            // check. Only an accepted node can reserve its number for the rest of the document.
            preferred.remove(number);
            String title = candidate.title();
            if (number == null) {
                nodes.add(new Heading(candidate.line(), null, title, "unnumbered_heading", 1, null));
                stack.clear();
                continue;
            }
            if (candidate.dateLike()) {
                continue;
            }
            if (candidate.valueLike()) {
                continue;
            }
            if ("alpha".equals(candidate.numberKind())) {
                Heading parent = deepestNumeric(stack);
                if (parent == null) {
                    continue;
                }
                boolean paragraph = !candidate.titleLike() && parent.level() > 1
                        && candidate.rawText().startsWith(number + ".") && title.length() > 200
                        && (number.equals("a") || fields.contains(parent.number() + "/" + (char) (number.charAt(0) - 1)));
                if ((!paragraph && !candidate.titleLike()) || title.isEmpty()
                        || !Character.isUpperCase(title.codePointAt(0))
                        || candidate.rawText().startsWith(number + ")") && title.contains(":")) {
                    continue;
                }
                String key = (parent.number() == null ? "?" : parent.number()) + "/" + number;
                if (!fields.add(key)) {
                    continue;
                }
                while (!stack.isEmpty() && stack.peekLast().level() >= parent.level() + 1) stack.pollLast();
                var child = new Heading(candidate.line(), number, title,
                        paragraph ? "numbered_paragraph" : "subpoint", parent.level() + 1, parent.line());
                stack.addLast(child);
                nodes.add(child);
                continue;
            }
            int depth = number.split("\\.").length;
            if (byNumber.containsKey(number)) {
                continue;
            }
            if (number.matches(".*(?:^|[.])(?:0[0-9]*|[0-9]{9,})(?:[.]|$).*")) {
                continue;
            }
            if (depth == 1) {
                if (!candidate.titleLike() || Integer.parseInt(number) != lastTopLevel + 1) {
                    continue;
                }
            } else if (candidate.title().isBlank()) {
                continue;
            }

            String expectedParent = depth == 1 ? null : number.substring(0, number.lastIndexOf('.'));
            Heading parent = expectedParent == null ? null : byNumber.get(expectedParent);
            if (parent != null) {
                int next = lastChild.getOrDefault(expectedParent, 0) + 1;
                var earlier = preferred.get(expectedParent + "." + next);
                int suffix = Integer.parseInt(number.substring(number.lastIndexOf('.') + 1));
                if (suffix > next && earlier != null && earlier.page() > candidate.page()) {
                    continue;
                }
            }
            if (parent != null && !number.startsWith(lastTopLevel + ".")) {
                continue;
            }
            if (parent == null && depth > 1) {
                issues.add("unresolved parent candidate: " + number + " on page " + candidate.page());
                continue;
            }
            while (!stack.isEmpty() && stack.peekLast().level() >= depth) stack.pollLast();
            boolean introducesList = title.matches("(?iu).*\\bbestehend(?: aus)?$");
            String type = candidate.titleLike() && !introducesList ? "heading" : "numbered_paragraph";
            var heading = new Heading(candidate.line(), number, title, type, depth,
                    parent == null ? null : parent.line());
            stack.addLast(heading);
            nodes.add(heading);
            byNumber.put(number, heading);
            if (depth == 1) lastTopLevel = Integer.parseInt(number);
            if (expectedParent != null) {
                int index = Integer.parseInt(number.substring(number.lastIndexOf('.') + 1));
                lastChild.merge(expectedParent, index, Math::max);
            }
        }
        if (nodes.isEmpty()) issues.add("no reconstructed structural nodes");
        return new Structure(List.copyOf(nodes), List.copyOf(issues));
    }

    private static int confidence(HeadingScanner.Candidate c) {
        int score = 2;
        if (c.titleLike()) score++;
        if (c.title().matches("(?i)^(Ausgangslage|Einleitung|Sachverhalt|Erwägungen|Beschluss|Gesamtwürdigung|Dispositiv|Begründung|Kosten)(?: .*|$)")) score += 8;
        if (c.title().matches(".*, [0-9]{4} [^,]+.*")) score -= 5;
        if (Character.isUpperCase(c.title().codePointAt(0))) score++;
        if (c.aligned()) score += 4;
        return score;
    }

    private static Heading deepestNumeric(Deque<Heading> stack) {
        for (var iterator = stack.descendingIterator(); iterator.hasNext(); ) {
            Heading heading = iterator.next();
            if (heading.number() != null && heading.number().matches("\\d+(?:\\.\\d+)*")) return heading;
        }
        return null;
    }

}
