package dev.peanuts.i18n;

// AMENDOIM: the app in Brazilian Portuguese. Upstream writes its words in English straight into the code (~13 thousand strings in 580 files), so the
// translation is a layer over the screens instead of string resources: a dictionary (assets/i18n/pt-BR.tsv, English TAB Portuguese) applied to every TextView of
// every window of the process (WindowInspector's windows; each TextView gets a TransformationMethod, so its getText() stays English for the app's
// own code and only the screen shows Portuguese), to toasts (Tr.makeText) and to the few places that
// call t() themselves. Upstream's files stay as they are, so its merges keep merging, and any text the dictionary lacks stays in English.
//
// The dictionary's lines: an exact text; or a pattern whose {0} {1}... stand for any text (itself translated when it can be: "Default ({0})" with "Handheld");
// lines starting with # are comments; \n and \t inside are a line break and a tab. A text none matches is tried in parts: around its emoji and bullets, line by
// line, at " · ", then sentence by sentence.
//
// The language: Settings › App › Look › App language (KEYS): the phone's (the default: Portuguese where the phone's language is Portuguese, English elsewhere),
// English or Portuguese (Brazil). Read when the process starts (NxApp, every process); a change restarts the launcher (apply).

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class Tr {
    private Tr() {}

    /** The choices of App language: the phone's, English, Portuguese (Brazil) */
    public static final String[] KEYS = {"", "en", "pt-BR"};
    public static final String[] NAMES = {"Phone's language", "English", "Português (Brasil)"};
    private static final String FILE = "amendoim_language", KEY = "app_language";
    private static final String DICT = "i18n/pt-BR.tsv";
    private static final String MID_SEP = " " + (char) 0xB7 + " ";   // where a shown text joins parts (PUi.joined draws a bar; upstream's screens may still write the dot): split there to translate each part

    private static volatile boolean on;
    private static Map<String, String> exact = new HashMap<>();
    private static final List<Tpl> tpls = new ArrayList<>();
    private static final Map<String, String> cache = new LinkedHashMap<String, String>(512, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, String> e) { return size() > 6000; }
    };
    private static final String MISS = new String("\u0000");

    /** Whether the screens are being translated (Portuguese chosen, or the phone's language is Portuguese) */
    public static boolean on() { return on; }

    /** The choice kept, one of KEYS */
    public static String choice(Context c) { return prefs(c).getString(KEY, ""); }
    private static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE); }

    /** The language the screens are in, as a name for the settings row */
    public static String current(Context c) {
        String k = choice(c);
        for (int i = 1; i < KEYS.length; i++) if (KEYS[i].equals(k)) return NAMES[i];
        return t(NAMES[0]) + " (" + (phonePortuguese() ? NAMES[2] : NAMES[1]) + ")";
    }

    private static boolean phonePortuguese() { return "pt".equals(Locale.getDefault().getLanguage()); }

    /** At the process's start (NxApp) */
    public static void install(Application app) {
        String k = choice(app);
        boolean want = k.isEmpty() ? phonePortuguese() : k.equals("pt-BR");
        if (want) load(app);
        on = want && !exact.isEmpty();
        if (on) Watch.start();
    }

    /** Keeps a choice of KEYS and restarts the launcher in that language */
    public static void apply(Activity a, String key) {
        prefs(a).edit().putString(KEY, key).commit();
        Intent i = a.getPackageManager().getLaunchIntentForPackage(a.getPackageName());
        if (i == null) { a.recreate(); return; }
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        a.startActivity(i);
        a.finishAffinity();
        Runtime.getRuntime().exit(0);   // the next start reads the choice (install) with nothing on the screens built in the other language
    }

    // ---- the dictionary ----

    private static final class Tpl {
        final String[] parts;   // the literal parts around the holes: parts.length = holes + 1
        final Pattern re;
        final String pt;        // the Portuguese with {0} {1}...
        final String head;      // parts[0], or the longest part when parts[0] is empty
        final int fixed;        // the length of its literal parts
        final boolean weak;     // few letters of its own ("{0} of {1}"): its holes must be numbers or texts the dictionary has, so a game's name stays as it is
        Tpl(String en, String pt, String[] parts, Pattern re) {
            this.parts = parts; this.re = re; this.pt = pt;
            String h = parts[0];
            if (h.isEmpty()) for (String p : parts) if (p.length() > h.length()) h = p;
            this.head = h;
            int letters = 0, len = 0;
            for (String p : parts) { len += p.length(); for (int i = 0; i < p.length(); i++) if (Character.isLetter(p.charAt(i))) letters++; }
            this.fixed = len;
            this.weak = letters < 4;
        }
    }
    private static final Pattern HOLE = Pattern.compile("\\{(\\d)\\}");

    private static synchronized void load(Context c) {
        Map<String, String> m = new HashMap<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getAssets().open(DICT), StandardCharsets.UTF_8))) {
            for (String l; (l = r.readLine()) != null; ) {
                if (l.isEmpty() || l.startsWith("#")) continue;
                int tab = l.indexOf('\t');
                if (tab <= 0 || tab == l.length() - 1) continue;
                String en = unesc(l.substring(0, tab)), pt = unesc(l.substring(tab + 1));
                if (en.equals(pt)) continue;
                Matcher h = HOLE.matcher(en);
                if (h.find()) addTpl(en, pt);
                else m.put(en, pt);
            }
        } catch (Exception e) {
            Log.w("peanuts", "translation: dictionary not read: " + e);
        }
        exact = m;
        tpls.sort((x, y) -> y.fixed - x.fixed);   // the most specific first: "On · {0} of {1} items" before "On {0}"
        Log.i("peanuts", "translation: pt-BR, " + m.size() + " texts and " + tpls.size() + " patterns");
    }

    private static void addTpl(String en, String pt) {
        List<String> parts = new ArrayList<>();
        StringBuilder re = new StringBuilder("^");
        Matcher h = HOLE.matcher(en);
        int at = 0, holes = 0;
        while (h.find()) {
            String lit = en.substring(at, h.start());
            parts.add(lit);
            re.append(Pattern.quote(lit)).append("(.+?)");
            at = h.end();
            holes++;
        }
        String tail = en.substring(at);
        parts.add(tail);
        re.append(Pattern.quote(tail)).append('$');
        // The English's holes are numbered in their order ({0} {1}...); the Portuguese may put them in another order, by number
        tpls.add(new Tpl(en, pt, parts.toArray(new String[0]), Pattern.compile(re.toString(), Pattern.DOTALL)));
    }

    private static String unesc(String s) {
        if (s.indexOf('\\') < 0) return s;
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                b.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else b.append(ch);
        }
        return b.toString();
    }

    // ---- translating ----

    /** The text in the screens' language: itself when off or when the dictionary lacks it */
    public static CharSequence t(CharSequence s) {
        if (!on || s == null || s.length() == 0) return s;
        if (s instanceof Spanned) {
            Spanned sp = (Spanned) s;
            Object[] spans = sp.getSpans(0, sp.length(), Object.class);
            if (spans.length > 0) return spanned(sp, spans);
        }
        String r = tr(s.toString(), 0);
        return r == null ? s : r;
    }

    /** t() for a String */
    public static String s(String s) {
        if (!on || s == null || s.isEmpty()) return s;
        String r = tr(s, 0);
        return r == null ? s : r;
    }

    /** Toast.makeText with the text translated (the system draws a text toast itself, past the screens' walk) */
    public static Toast makeText(Context c, CharSequence s, int duration) { return android.widget.Toast.makeText(c, t(s), duration); }   // the system toast itself, as Toasts' own fallback: a screen calls Toasts.makeText
    public static Toast makeText(Context c, int res, int duration) { return android.widget.Toast.makeText(c, t(c.getText(res)), duration); }

    /** The translation, or null when there is none */
    private static String tr(String s, int depth) {
        if (!hasWord(s)) return null;
        synchronized (cache) {
            String c = cache.get(s);
            if (c != null) return c == MISS ? null : c;
        }
        String r = find(s, depth);
        synchronized (cache) { cache.put(s, r == null ? MISS : r); }
        return r;
    }

    private static boolean hasWord(String s) {
        int run = 0;
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) { if (++run >= 2) return true; } else run = 0;
        }
        return false;
    }

    private static String find(String s, int depth) {
        String r = exact.get(s);
        if (r != null) return r;
        // Emoji, bullets and spaces around the words ("●  Ready", "🎮 Controls", "Folders:")
        int a = 0, b = s.length();
        while (a < b && !Character.isLetterOrDigit(s.codePointAt(a)) && s.charAt(a) != '(' && s.charAt(a) != '"' && s.charAt(a) != '“') a += Character.charCount(s.codePointAt(a));
        while (b > a && (Character.isWhitespace(s.charAt(b - 1)) || s.charAt(b - 1) == ':' || s.charAt(b - 1) == '…')) b--;
        if (a > 0 || b < s.length()) {
            String core = s.substring(a, b);
            String c = core.isEmpty() ? null : exact.get(core);
            if (c == null && depth < 4 && !core.isEmpty() && !core.equals(s)) c = tpl(core, depth);
            if (c != null) return s.substring(0, a) + c + s.substring(b);
        }
        if (depth >= 4) return null;
        r = tpl(s, depth);
        if (r != null) return r;
        r = parts(s, "\n", depth);
        if (r == null) r = parts(s, MID_SEP, depth);
        if (r == null) r = parts(s, " — ", depth);
        if (r == null) r = sentences(s, depth);
        return r;
    }

    private static String tpl(String s, int depth) {
        next:
        for (Tpl t : tpls) {
            if (t.parts[0].isEmpty() ? !s.contains(t.head) : !s.startsWith(t.head)) continue;
            if (!s.endsWith(t.parts[t.parts.length - 1])) continue;
            Matcher m = t.re.matcher(s);
            if (!m.matches()) continue;
            String[] got = new String[m.groupCount()];
            for (int i = 0; i < got.length; i++) {
                String g = m.group(i + 1);
                String x = tr(g, depth + 1);
                if (x == null && t.weak && hasWord(g)) continue next;
                got[i] = x == null ? g : x;
            }
            Matcher h = HOLE.matcher(t.pt);
            StringBuffer out = new StringBuffer();
            while (h.find()) {
                int n = h.group(1).charAt(0) - '0';
                h.appendReplacement(out, Matcher.quoteReplacement(n < got.length ? got[n] : ""));
            }
            h.appendTail(out);
            return out.toString();
        }
        return null;
    }

    /** The text split at sep, each part translated on its own; null when no part was */
    private static String parts(String s, String sep, int depth) {
        if (!s.contains(sep)) return null;
        String[] p = s.split(Pattern.quote(sep), -1);
        boolean any = false;
        for (int i = 0; i < p.length; i++) {
            String x = p[i].isEmpty() ? null : tr(p[i], depth + 1);
            if (x != null) { p[i] = x; any = true; }
        }
        return any ? String.join(sep, p) : null;
    }

    private static final Pattern SENT = Pattern.compile("(?<=[.!?;:)])\\s+(?=[A-Z0-9(\"“])");

    private static String sentences(String s, int depth) {
        Matcher m = SENT.matcher(s);
        List<int[]> cuts = new ArrayList<>();
        while (m.find()) cuts.add(new int[]{m.start(), m.end()});
        if (cuts.isEmpty()) return null;
        StringBuilder out = new StringBuilder();
        boolean any = false;
        int at = 0;
        for (int i = 0; i <= cuts.size(); i++) {
            int end = i < cuts.size() ? cuts.get(i)[0] : s.length();
            String piece = s.substring(at, end);
            String x = tr(piece, depth + 1);
            if (x != null) any = true;
            out.append(x != null ? x : piece);
            if (i < cuts.size()) { out.append(s, cuts.get(i)[0], cuts.get(i)[1]); at = cuts.get(i)[1]; }
        }
        return any ? out.toString() : null;
    }

    /** A styled text: whole when the dictionary has it (spans over all of it kept), else each run between span edges on its own */
    private static CharSequence spanned(Spanned sp, Object[] spans) {
        String plain = sp.toString();
        String whole = tr(plain, 0);
        if (whole != null) {
            SpannableStringBuilder b = new SpannableStringBuilder(whole);
            for (Object o : spans)
                if (sp.getSpanStart(o) == 0 && sp.getSpanEnd(o) == plain.length()) b.setSpan(o, 0, whole.length(), sp.getSpanFlags(o));
            return b;
        }
        List<Integer> edges = new ArrayList<>();
        for (int i = 0; i < plain.length(); ) { edges.add(i); i = sp.nextSpanTransition(i, plain.length(), Object.class); }
        edges.add(plain.length());
        StringBuilder out = new StringBuilder();
        int[] map = new int[plain.length() + 1];   // each old edge's new offset
        boolean any = false;
        for (int e = 0; e + 1 < edges.size(); e++) {
            int s0 = edges.get(e), s1 = edges.get(e + 1);
            map[s0] = out.length();
            String piece = plain.substring(s0, s1);
            String x = tr(piece, 0);
            if (x != null) any = true;
            out.append(x != null ? x : piece);
        }
        if (!any) return sp;
        map[plain.length()] = out.length();
        SpannableStringBuilder b = new SpannableStringBuilder(out);
        for (Object o : spans) {
            int st = sp.getSpanStart(o), en = sp.getSpanEnd(o);
            if (st < 0 || en < 0) continue;
            int ns = map[st], ne = map[en];
            if (ns > ne || ne > b.length()) continue;
            try { b.setSpan(o, ns, ne, sp.getSpanFlags(o)); } catch (RuntimeException ignored) {}
        }
        return b;
    }

    // ---- the screens ----

    /** Every window of the process (activities, dialogs, sheets, pop-ups): each found is walked before each of its draws */
    private static final class Watch implements Runnable {
        private static final Handler H = new Handler(Looper.getMainLooper());
        private static final WeakHashMap<View, Boolean> roots = new WeakHashMap<>();
        static void start() { H.post(new Watch()); }
        @Override public void run() {
            try {
                for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                    if (roots.containsKey(root)) continue;
                    roots.put(root, Boolean.TRUE);
                    Walker w = new Walker(root);
                    root.getViewTreeObserver().addOnPreDrawListener(w);
                    w.walk(root);
                }
            } catch (Throwable e) {
                Log.w("peanuts", "translation: windows not read: " + e);
            }
            H.postDelayed(this, 250);
        }
    }

    private static final WeakHashMap<TextView, CharSequence> seenHint = new WeakHashMap<>();

    private static final class Walker implements ViewTreeObserver.OnPreDrawListener {
        private final java.lang.ref.WeakReference<View> root;
        private boolean changed;
        Walker(View r) { root = new java.lang.ref.WeakReference<>(r); }
        @Override public boolean onPreDraw() {
            View r = root.get();
            if (r == null || !on) return true;
            changed = false;
            walk(r);
            return !changed;   // a text changed: this draw waits for its layout (no frame in English first)
        }
        void walk(View v) {
            if (v.getVisibility() == View.GONE) return;
            if (v instanceof TextView) text((TextView) v);
            if (v instanceof ViewGroup) {
                ViewGroup g = (ViewGroup) v;
                for (int i = 0, n = g.getChildCount(); i < n; i++) walk(g.getChildAt(i));
            }
        }
        private void text(TextView tv) {
            // The words on the screen through a TransformationMethod (as All caps is): getText() keeps the English the app's own code compares and reads back,
            // and every later setText is translated as it is set. Not for typed text, selectable text or links (offsets on the screen are the original's)
            if (!(tv instanceof EditText) && !tv.isTextSelectable() && tv.getMovementMethod() == null) {
                android.text.method.TransformationMethod tm = tv.getTransformationMethod();
                if (!(tm instanceof Shown) && !(tm instanceof android.text.method.PasswordTransformationMethod)) {
                    CharSequence before = tv.getText();
                    tv.setTransformationMethod(new Shown(tm));
                    if (t(before) != before) changed = true;
                }
            }
            CharSequence hint = tv.getHint();
            if (hint != null && hint != seenHint.get(tv)) {
                CharSequence x = t(hint);
                if (x != hint && x != null) tv.setHint(x);
                seenHint.put(tv, tv.getHint());
            }
        }
    }

    /** The translation as a TextView's transformation, over the one it had (single line, all caps) */
    private static final class Shown implements android.text.method.TransformationMethod {
        private final android.text.method.TransformationMethod inner;
        Shown(android.text.method.TransformationMethod inner) { this.inner = inner; }
        @Override public CharSequence getTransformation(CharSequence source, View view) {
            CharSequence x = source == null ? null : t(source);
            return inner != null ? inner.getTransformation(x, view) : x;
        }
        @Override public void onFocusChanged(View view, CharSequence sourceText, boolean focused, int direction, android.graphics.Rect previouslyFocusedRect) {
            if (inner != null) inner.onFocusChanged(view, sourceText, focused, direction, previouslyFocusedRect);
        }
    }
}
