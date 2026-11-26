package neontd.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Sprache der Oberfläche. Alle Texte stehen im Code auf Deutsch; ist Englisch gewählt, übersetzt {@link #tr} sie
 * beim Zeichnen über das Wörterbuch {@link I18nDict} (Paare Deutsch/Englisch, {0} … als Platzhalter für Zahlen und
 * Namen). Unbekannte Texte bleiben, wie sie sind.
 */
public final class I18n {
    /** Schlüssel im Speicher: "de" oder "en". */
    public static final String KEY = "neontd.lang";

    private static boolean en;
    private static Map<String, String> exact;
    private static Map<String, String> upper;
    private static Map<String, String> lower;
    private static List<Pat> patterns;
    private static List<Pat> upperPatterns;
    private static final Map<String, String> CACHE = new HashMap<>();

    private I18n() {
    }

    public static boolean english() {
        return en;
    }

    /** "de" oder "en". */
    public static String lang() {
        return en ? "en" : "de";
    }

    public static void set(String lang) {
        boolean e = "en".equals(lang);
        if (e != en) {
            en = e;
            CACHE.clear();
        }
    }

    private static final class Pat {
        final String[] lits;
        final int[] order;
        final String out;
        final int weight;

        Pat(String[] lits, int[] order, String out, int weight) {
            this.lits = lits;
            this.order = order;
            this.out = out;
            this.weight = weight;
        }
    }

    private static void build() {
        exact = new HashMap<>();
        upper = new HashMap<>();
        lower = new HashMap<>();
        patterns = new ArrayList<>();
        upperPatterns = new ArrayList<>();
        String[] d = I18nDict.pairs();
        for (int i = 0; i + 1 < d.length; i += 2) {
            String de = d[i];
            String out = d[i + 1];
            if (de.indexOf('{') < 0) {
                exact.put(de, out);
                String up = de.toUpperCase();
                if (!upper.containsKey(up)) {
                    upper.put(up, out.toUpperCase());
                }
                String low = de.toLowerCase();
                if (!lower.containsKey(low)) {
                    lower.put(low, out);
                }
                continue;
            }
            List<String> lits = new ArrayList<>();
            List<Integer> order = new ArrayList<>();
            StringBuilder lit = new StringBuilder();
            int weight = 0;
            int p = 0;
            while (p < de.length()) {
                char c = de.charAt(p);
                int close = c == '{' ? de.indexOf('}', p) : -1;
                if (close > p + 1 && isNumber(de, p + 1, close)) {
                    lits.add(lit.toString());
                    lit.setLength(0);
                    order.add(Integer.parseInt(de.substring(p + 1, close)));
                    p = close + 1;
                } else {
                    lit.append(c);
                    if (Character.isLetter(c)) {
                        weight++;
                    }
                    p++;
                }
            }
            lits.add(lit.toString());
            if (weight < 2) {
                continue;
            }
            int[] o = new int[order.size()];
            for (int k = 0; k < o.length; k++) {
                o[k] = order.get(k);
            }
            String[] ls = lits.toArray(new String[0]);
            patterns.add(new Pat(ls, o, out, weight));
            String[] us = new String[ls.length];
            for (int k = 0; k < ls.length; k++) {
                us[k] = ls[k].toUpperCase();
            }
            upperPatterns.add(new Pat(us, o, out.toUpperCase(), weight));
        }
        patterns.sort((a, b) -> b.weight - a.weight);
        upperPatterns.sort((a, b) -> b.weight - a.weight);
    }

    private static boolean isNumber(String s, int from, int to) {
        for (int i = from; i < to; i++) {
            if (s.charAt(i) < '0' || s.charAt(i) > '9') {
                return false;
            }
        }
        return true;
    }

    /** Füllt Platzhalter {@code gi} ab {@code pos}: kürzeste Treffer zuerst, bei Bedarf zurück und länger. */
    private static boolean match(String s, String[] lits, int gi, int pos, int end, String[] groups) {
        if (gi == lits.length - 2) {
            if (end <= pos) {
                return false;
            }
            groups[gi] = s.substring(pos, end);
            return true;
        }
        String lit = lits[gi + 1];
        int from = pos + 1;
        while (true) {
            int at = s.indexOf(lit, from);
            if (at < 0 || at + lit.length() > end) {
                return false;
            }
            groups[gi] = s.substring(pos, at);
            if (match(s, lits, gi + 1, at + lit.length(), end, groups)) {
                return true;
            }
            from = at + 1;
        }
    }

    private static String apply(Pat p, String core) {
        String[] lits = p.lits;
        String last = lits[lits.length - 1];
        if (!core.startsWith(lits[0]) || !core.endsWith(last) || core.length() - last.length() <= lits[0].length()) {
            return null;
        }
        String[] groups = new String[p.order.length];
        if (!match(core, lits, 0, lits[0].length(), core.length() - last.length(), groups)) {
            return null;
        }
        for (String g : groups) {
            if (g == null || g.isEmpty() || !hasLetterOrDigit(g) || g.indexOf('·') >= 0) {
                return null;
            }
        }
        StringBuilder sb = new StringBuilder();
        String out = p.out;
        int i = 0;
        while (i < out.length()) {
            char c = out.charAt(i);
            int close = c == '{' ? out.indexOf('}', i) : -1;
            if (close > i + 1 && isNumber(out, i + 1, close)) {
                int n = Integer.parseInt(out.substring(i + 1, close));
                for (int k = 0; k < p.order.length; k++) {
                    if (p.order[k] == n) {
                        String g = groups[k];
                        sb.append(g.length() < core.length() ? tr(g) : g);
                        break;
                    }
                }
                i = close + 1;
            } else {
                sb.append(c);
                i++;
            }
        }
        return sb.toString();
    }

    private static boolean hasLetterOrDigit(String s) {
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetterOrDigit(s.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasWord(String s) {
        int run = 0;
        for (int i = 0; i < s.length(); i++) {
            if (Character.isLetter(s.charAt(i))) {
                if (++run >= 2) {
                    return true;
                }
            } else {
                run = 0;
            }
        }
        return false;
    }

    private static String lookup(String core) {
        String hit = exact.get(core);
        if (hit != null) {
            return hit;
        }
        for (Pat p : patterns) {
            String r = apply(p, core);
            if (r != null) {
                return r;
            }
        }
        boolean caps = core.equals(core.toUpperCase());
        if (caps) {
            hit = upper.get(core);
            if (hit != null) {
                return hit;
            }
            for (Pat p : upperPatterns) {
                String r = apply(p, core);
                if (r != null) {
                    return r.toUpperCase();
                }
            }
            return null;
        }
        hit = lower.get(core.toLowerCase());
        if (hit != null) {
            return recase(core, hit);
        }
        return null;
    }

    /** Übernimmt die Schreibweise des Originals ("Abschuss-Serie" → "Kill Streak", "Gift" → "Poison"). */
    private static String recase(String original, String english) {
        if (!english.equals(english.toUpperCase())) {
            return english;
        }
        boolean words = false;
        for (int i = 1; i < original.length(); i++) {
            char prev = original.charAt(i - 1);
            if ((prev == ' ' || prev == '-') && Character.isUpperCase(original.charAt(i))) {
                words = true;
                break;
            }
        }
        StringBuilder sb = new StringBuilder(english.length());
        boolean start = true;
        for (int i = 0; i < english.length(); i++) {
            char c = english.charAt(i);
            boolean up = start && (i == 0 || words);
            sb.append(up ? Character.toUpperCase(c) : Character.toLowerCase(c));
            start = c == ' ' || c == '-';
        }
        return sb.toString();
    }

    private static String deep(String core) {
        String r = lookup(core);
        if (r != null) {
            return r;
        }
        for (String sep : new String[] {"·", " – ", ": "}) {
            int at = core.indexOf(sep);
            if (at < 0) {
                continue;
            }
            List<String> parts = new ArrayList<>();
            int from = 0;
            while (at >= 0) {
                parts.add(core.substring(from, at));
                from = at + sep.length();
                at = core.indexOf(sep, from);
            }
            parts.add(core.substring(from));
            boolean any = false;
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < parts.size(); i++) {
                String part = parts.get(i);
                String t = part.trim();
                String done = t.isEmpty() ? null : deep(t);
                if (done != null) {
                    any = true;
                    int lead = part.indexOf(t);
                    sb.append(part, 0, lead).append(done).append(part.substring(lead + t.length()));
                } else {
                    sb.append(part);
                }
                if (i < parts.size() - 1) {
                    sb.append(sep);
                }
            }
            if (any) {
                return sb.toString();
            }
        }
        int a = 0;
        while (a < core.length() && !Character.isLetterOrDigit(core.charAt(a))) {
            a++;
        }
        int b = core.length();
        while (b > a && "!?.:…".indexOf(core.charAt(b - 1)) >= 0) {
            b--;
        }
        if ((a > 0 || b < core.length()) && b > a) {
            String inner = deep(core.substring(a, b));
            if (inner != null) {
                return core.substring(0, a) + inner + core.substring(b);
            }
        }
        return null;
    }

    private static String collapse(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        boolean space = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == ' ' || c == '\n' || c == '\t') {
                if (!space) {
                    sb.append(' ');
                }
                space = true;
            } else {
                sb.append(c);
                space = false;
            }
        }
        return sb.toString().trim();
    }

    /** Übersetzt einen deutschen Text ins Englische, wenn Englisch gewählt ist; sonst bleibt er unverändert. */
    public static String tr(String s) {
        if (!en || s == null || s.isEmpty() || !hasWord(s)) {
            return s;
        }
        String hit = CACHE.get(s);
        if (hit != null) {
            return hit;
        }
        if (exact == null) {
            build();
        }
        String core = collapse(s);
        String r = deep(core);
        String out = r == null ? s : r;
        if (CACHE.size() > 4000) {
            CACHE.clear();
        }
        CACHE.put(s, out);
        return out;
    }
}
