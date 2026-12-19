package com.wikiterms.flashcards;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.LruCache;
import java.io.InputStream;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

public class MainActivity extends Activity {

    // Colours
    static final int BG = 0xFFFF5A36, INK = 0xFF1D1410, CARD = 0xFFFFFFFF, SOFT = 0xFFFFF1EA,
            ACC = 0xFFFFD23F, MUT = 0xFF6B5A52, OK = 0xFF2FBF71, DARK_BG = 0xFFE04A2A;
    static final String[] CAT_KEYS = {"s", "c", "p"};
    static final String[] CAT_NAMES = {"Science & Technology", "Society, History & Culture", "Politics, Economics & Law"};
    static final int[] CAT_COLORS = {0xFF1E7BE6, 0xFF9B4DCA, 0xFF12A36B};

    static final class Term {
        final String t, c, e, d, p, author, license, source, pic;
        final int n;
        Term(int i, String[] r) { n = i; t = r[0]; c = r[1]; e = r[2]; d = r[3]; p = r[4]; author = r[5]; license = r[6]; source = r[7]; pic = r[8]; }
    }

    final List<Term> all = new ArrayList<Term>();
    final List<Integer> order = new ArrayList<Integer>();
    final Set<String> known = new HashSet<String>();
    final Random rnd = new Random();
    SharedPreferences prefs;

    int mode = 0;            // 0 cards, 1 quiz, 2 list
    String cat = "all";
    String letter = "all";   // "all" or a first letter such as "A" or "B"
    boolean rev = false, onlyNew = false, flipped = false, busy = false;
    int pos = 0;

    // quiz state
    Term qAns; List<Term> qOpts; int qPick = -1, qN = 0, qOk = 0;

    // views
    LinearLayout root, content;
    TextView[] tabs = new TextView[3];
    TextView stat1, stat2;
    ProgressBar bar;
    FrameLayout slot;
    SwipeCard card;
    FrameLayout front, back;
    TextView prevBtn, nextBtn;

    // ---------- lifecycle ----------
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().setStatusBarColor(DARK_BG);
        getWindow().setNavigationBarColor(BG);
        for (int i = 0; i < Terms.A.length; i++) all.add(new Term(i, Terms.A[i]));
        for (int i = 0; i < all.size(); i++) order.add(i);
        prefs = getSharedPreferences("flashcards", MODE_PRIVATE);
        known.addAll(prefs.getStringSet("known", new HashSet<String>()));

        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(16), dp(14), dp(16), dp(12));

        TextView title = tv("Wikipedia Terms Flashcards", 24, Color.WHITE, true);
        root.addView(title);
        TextView sub = tv(Terms.A.length + " terms mula sa Wikipedia", 14, 0xEEFFFFFF, false);
        root.addView(sub);

        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setPadding(0, dp(10), 0, dp(8));
        String[] tn = {"Flashcards", "Quiz", "Lahat"};
        for (int i = 0; i < 3; i++) {
            final int m = i;
            tabs[i] = pill(tn[i], 0, Color.WHITE);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1);
            if (i > 0) lp.leftMargin = dp(8);
            tabRow.addView(tabs[i], lp);
            tabs[i].setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { setMode(m); }
            });
        }
        root.addView(tabRow);

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(root);
        setMode(0);
    }

    @Override
    public void onBackPressed() {
        if (mode != 0) setMode(0); else super.onBackPressed();
    }

    void save() {
        prefs.edit().putStringSet("known", new HashSet<String>(known)).apply();
    }

    // ---------- helpers ----------
    int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    GradientDrawable round(int color, float r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    TextView pill(String s, int bg, int fg) {
        TextView t = tv(s, 15, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(14), 0, dp(14), 0);
        t.setBackground(round(bg, 14));
        t.setMinHeight(dp(44));
        t.setClickable(true);
        t.setSingleLine(true);
        return t;
    }

    View tag(Term x) {
        int i = catIndex(x.c);
        TextView t = tv(CAT_NAMES[i], 12, Color.WHITE, true);
        t.setPadding(dp(10), dp(3), dp(10), dp(3));
        t.setBackground(round(CAT_COLORS[i], 99));
        LinearLayout w = new LinearLayout(this);
        w.addView(t);
        return w;
    }

    int catIndex(String k) {
        for (int i = 0; i < 3; i++) if (CAT_KEYS[i].equals(k)) return i;
        return 0;
    }

    LinearLayout box(String head, String body, float sp, boolean bold) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setBackground(round(SOFT, 16));
        b.setPadding(dp(14), dp(10), dp(14), dp(12));
        b.addView(tv(head, 13, MUT, true));
        TextView t = tv(body, sp, INK, bold);
        t.setLineSpacing(0, 1.2f);
        b.addView(t);
        return b;
    }

    LinearLayout.LayoutParams lp(int w, int h, float weight, int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(w, h, weight);
        l.topMargin = dp(top);
        return l;
    }

    List<Term> deck() {
        List<Term> d = new ArrayList<Term>();
        for (int i : order) {
            Term x = all.get(i);
            if (inFilter(x) && (!onlyNew || !known.contains(x.t))) d.add(x);
        }
        return d;
    }

    List<Term> inCat() {
        List<Term> d = new ArrayList<Term>();
        for (Term x : all) if (inFilter(x)) d.add(x);
        return d;
    }

    static String letterOf(Term x) { return x.t.substring(0, 1).toUpperCase(); }

    boolean inFilter(Term x) {
        return (cat.equals("all") || x.c.equals(cat)) && (letter.equals("all") || letterOf(x).equals(letter));
    }

    void pickLetter() {
        final List<String> ls = new ArrayList<String>();
        for (Term x : all) if (!ls.contains(letterOf(x))) ls.add(letterOf(x));
        Collections.sort(ls);
        final String[] items = new String[ls.size() + 1];
        items[0] = "Lahat ng letra (" + all.size() + ")";
        for (int i = 0; i < ls.size(); i++) {
            int n = 0;
            for (Term x : all) if (letterOf(x).equals(ls.get(i))) n++;
            items[i + 1] = "Letrang " + ls.get(i) + " (" + n + ")";
        }
        new AlertDialog.Builder(this).setTitle("Pumili ng letra")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        letter = w == 0 ? "all" : ls.get(w - 1);
                        pos = 0; flipped = false; qAns = null;
                        setMode(mode);
                    }
                }).show();
    }

    void updateStats() {
        List<Term> c = inCat();
        int k = 0;
        for (Term x : c) if (known.contains(x.t)) k++;
        bar.setMax(c.size());
        bar.setProgress(k);
        stat2.setText("Kabisado: " + k + " / " + c.size());
    }

    // ---------- modes ----------
    void setMode(int m) {
        mode = m;
        for (int i = 0; i < 3; i++) {
            tabs[i].setBackground(round(i == m ? ACC : 0x2EFFFFFF, 14));
            tabs[i].setTextColor(i == m ? INK : Color.WHITE);
        }
        content.removeAllViews();
        content.setAlpha(0f);
        content.animate().alpha(1f).setDuration(180).start();
        buildTop();
        if (m == 0) buildCards();
        else if (m == 1) { qAns = null; buildQuiz(); }
        else buildList();
    }

    void buildTop() {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout opts = new LinearLayout(this);
        hs.addView(opts);

        String catLabel = "Lahat ng kategorya ▾";
        for (int i = 0; i < 3; i++) if (CAT_KEYS[i].equals(cat)) catLabel = CAT_NAMES[i] + " ▾";
        addOpt(opts, letter.equals("all") ? "Lahat ng letra ▾" : "Letrang " + letter + " ▾", !letter.equals("all"),
                new Runnable() { public void run() { pickLetter(); } });
        addOpt(opts, catLabel, false, new Runnable() { public void run() { pickCategory(); } });
        addOpt(opts, "Baligtad", rev, new Runnable() { public void run() {
            rev = !rev; flipped = false; qAns = null; setMode(mode); } });
        if (mode == 0) {
            addOpt(opts, "Shuffle", false, new Runnable() { public void run() {
                Collections.shuffle(order, rnd); pos = 0; flipped = false; setMode(0); } });
            addOpt(opts, "Hindi pa kabisado lang", onlyNew, new Runnable() { public void run() {
                onlyNew = !onlyNew; pos = 0; flipped = false; setMode(0); } });
        }
        addOpt(opts, "I-reset", false, new Runnable() { public void run() { confirmReset(); } });
        addOpt(opts, "Credits ng larawan", false, new Runnable() { public void run() { showCredits(); } });
        content.addView(hs);

        bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setProgressTintList(ColorStateList.valueOf(ACC));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(Color.WHITE));
        content.addView(bar, lp(-1, dp(10), 0, 10));

        LinearLayout sr = new LinearLayout(this);
        stat1 = tv("", 15, Color.WHITE, true);
        stat2 = tv("", 15, Color.WHITE, true);
        stat2.setGravity(Gravity.END);
        sr.addView(stat1, new LinearLayout.LayoutParams(0, -2, 1));
        sr.addView(stat2, new LinearLayout.LayoutParams(0, -2, 1));
        sr.setPadding(0, dp(4), 0, dp(10));
        content.addView(sr);
        updateStats();
    }

    void addOpt(LinearLayout row, String label, boolean on, final Runnable r) {
        TextView t = pill(label, on ? ACC : CARD, INK);
        t.setTextSize(14);
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(-2, dp(44));
        l.rightMargin = dp(8);
        row.addView(t, l);
        t.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { r.run(); } });
    }

    void pickCategory() {
        final String[] items = new String[4];
        items[0] = "Lahat ng kategorya (" + all.size() + ")";
        for (int i = 0; i < 3; i++) {
            int n = 0;
            for (Term x : all) if (x.c.equals(CAT_KEYS[i])) n++;
            items[i + 1] = CAT_NAMES[i] + " (" + n + ")";
        }
        new AlertDialog.Builder(this).setTitle("Pumili ng kategorya")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        cat = w == 0 ? "all" : CAT_KEYS[w - 1];
                        pos = 0; flipped = false; qAns = null;
                        setMode(mode);
                    }
                }).show();
    }

    void showCredits() {
        StringBuilder sb = new StringBuilder("Ang mga larawan ay galing sa Wikimedia Commons at ginamit ayon sa kanilang lisensya.\n\n");
        for (Term x : all) if (!x.pic.isEmpty()) sb.append(x.t).append("\n").append(x.author).append(" · ").append(x.license).append("\n").append(x.source).append("\n\n");
        TextView t = tv("", 13, INK, false);
        t.setAutoLinkMask(android.text.util.Linkify.WEB_URLS);
        t.setText(sb.toString());
        t.setPadding(dp(20), dp(12), dp(20), dp(12));
        ScrollView sv = new ScrollView(this);
        sv.addView(t);
        new AlertDialog.Builder(this).setTitle("Credits ng larawan").setView(sv).setPositiveButton("Sarado", null).show();
    }

    void confirmReset() {
        new AlertDialog.Builder(this).setTitle("I-reset ang progress?")
                .setMessage("Mabubura ang lahat ng minarkahan mong \"Alam ko na\" at babalik ka sa Card 1.")
                .setNegativeButton("Huwag", null)
                .setPositiveButton("I-reset", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        known.clear(); save();
                        order.clear();
                        for (int i = 0; i < all.size(); i++) order.add(i);
                        pos = 0; flipped = false; qN = 0; qOk = 0; qAns = null;
                        setMode(mode);
                    }
                }).show();
    }

    // ---------- flashcards ----------
    void buildCards() {
        slot = new FrameLayout(this);
        slot.setPadding(dp(2), dp(2), dp(2), dp(10));
        slot.setClipToPadding(false);
        content.addView(slot, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout nav = new LinearLayout(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        LinearLayout r1 = new LinearLayout(this), r2 = new LinearLayout(this);
        prevBtn = pill("← Nakaraan", CARD, INK);
        TextView no = pill("✗ Hindi pa", INK, Color.WHITE);
        TextView yes = pill("✓ Alam ko na", ACC, INK);
        nextBtn = pill("Susunod →", CARD, INK);
        LinearLayout.LayoutParams a = new LinearLayout.LayoutParams(0, dp(48), 1);
        LinearLayout.LayoutParams bb = new LinearLayout.LayoutParams(0, dp(48), 1);
        bb.leftMargin = dp(8);
        r1.addView(no, a); r1.addView(yes, bb);
        LinearLayout.LayoutParams c = new LinearLayout.LayoutParams(0, dp(48), 1);
        LinearLayout.LayoutParams dd = new LinearLayout.LayoutParams(0, dp(48), 1);
        dd.leftMargin = dp(8);
        r2.addView(prevBtn, c); r2.addView(nextBtn, dd);
        nav.addView(r1);
        nav.addView(r2, lp(-1, -2, 0, 8));
        content.addView(nav, lp(-1, -2, 0, 16));

        prevBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { go(-1); } });
        nextBtn.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { go(1); } });
        yes.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { mark(true); } });
        no.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { mark(false); } });

        bindCard();
    }

    void mark(boolean k) {
        List<Term> d = deck();
        if (pos >= d.size()) return;
        Term x = d.get(pos);
        if (k) known.add(x.t); else known.remove(x.t);
        save();
        updateStats();
        if (k && onlyNew) slide(1, null);   // card leaves the deck; same index shows the next one
        else go(1);
    }

    void go(final int dir) {
        if (busy) return;
        final int n = deck().size();
        if (dir < 0 && pos <= 0) { bump(); return; }
        if (dir > 0 && pos >= n) return;
        slide(dir, new Runnable() { public void run() { pos += dir; } });
    }

    void bump() {
        if (card == null) return;
        card.animate().cancel();
        card.setTranslationX(0);
        card.animate().translationX(dp(18)).setDuration(90).withEndAction(new Runnable() {
            public void run() {
                card.animate().translationX(0).setInterpolator(new OvershootInterpolator(3f)).setDuration(260).start();
            }
        }).start();
    }

    void slide(final int dir, final Runnable change) {
        busy = true;
        final float w = slot.getWidth() > 0 ? slot.getWidth() : dp(360);
        slot.animate().translationX(-dir * w * 0.4f).alpha(0f).setDuration(120)
                .setInterpolator(new DecelerateInterpolator()).withEndAction(new Runnable() {
            public void run() {
                if (change != null) change.run();
                flipped = false;
                bindCard();
                slot.setTranslationX(dir * w * 0.4f);
                slot.animate().translationX(0).alpha(1f).setDuration(220)
                        .setInterpolator(new DecelerateInterpolator(1.6f)).withEndAction(new Runnable() {
                    public void run() { busy = false; }
                }).start();
            }
        }).start();
    }

    void bindCard() {
        List<Term> d = deck();
        slot.removeAllViews();
        card = null;
        if (d.isEmpty()) {
            stat1.setText("");
            slot.addView(message("🎉", "Kabisado mo na lahat dito!",
                    "I-off ang \"Hindi pa kabisado lang\" o pumili ng ibang kategorya.", null, null));
            prevBtn.setEnabled(false); prevBtn.setAlpha(.4f);
            nextBtn.setEnabled(false); nextBtn.setAlpha(.4f);
            return;
        }
        if (pos < 0) pos = 0;
        if (pos >= d.size()) {
            pos = d.size();
            int k = 0;
            for (Term x : d) if (known.contains(x.t)) k++;
            stat1.setText("Tapos: " + d.size() + " / " + d.size());
            slot.addView(message("🏁", "Tapos mo na ang " + d.size() + " cards!",
                    "Kabisado: " + k + " / " + d.size(), "Ulitin mula Card 1", new Runnable() {
                        public void run() { if (!busy) slide(1, new Runnable() { public void run() { pos = 0; } }); }
                    }));
            prevBtn.setEnabled(true); prevBtn.setAlpha(1f);
            nextBtn.setEnabled(false); nextBtn.setAlpha(.4f);
            nextBtn.setText("Susunod →");
            return;
        }
        Term x = d.get(pos);
        stat1.setText("Card " + (pos + 1) + " / " + d.size());
        prevBtn.setEnabled(pos > 0); prevBtn.setAlpha(pos > 0 ? 1f : .4f);
        nextBtn.setEnabled(true); nextBtn.setAlpha(1f);
        nextBtn.setText(pos == d.size() - 1 ? "Tapusin ✓" : "Susunod →");

        card = new SwipeCard();
        card.setCameraDistance(dp(1200) * 10f);
        front = face(rev ? revFront(x) : front(x));
        back = face(rev ? revBack(x) : back(x));
        back.setVisibility(View.GONE);
        card.addView(front, new FrameLayout.LayoutParams(-1, -1));
        card.addView(back, new FrameLayout.LayoutParams(-1, -1));
        slot.addView(card, new FrameLayout.LayoutParams(-1, -1));
    }

    FrameLayout face(View inner) {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(round(CARD, 28));
        f.setElevation(dp(6));
        f.setPadding(dp(18), dp(18), dp(18), dp(18));
        f.addView(inner, new FrameLayout.LayoutParams(-1, -1));
        return f;
    }

    final LruCache<String, Bitmap> pics = new LruCache<String, Bitmap>(32 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    /** Photo of a term from assets/pics, decoded at roughly the size it is shown. */
    Bitmap pic(Term x, int sample) {
        String key = x.n + "/" + sample;
        Bitmap b = pics.get(key);
        if (b != null) return b;
        InputStream in = null;
        try {
            if (x.pic.isEmpty()) return placeholder(x);
            in = getAssets().open("pics/" + x.pic);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inSampleSize = sample;
            b = BitmapFactory.decodeStream(in, null, o);
            if (b != null) pics.put(key, b);
        } catch (Exception ignored) {
        } finally {
            try { if (in != null) in.close(); } catch (Exception ignored) { }
        }
        return b;
    }

    /** Shown when a term has no photo yet: the term on its category colour. */
    Bitmap placeholder(Term x) {
        String k = x.n + "/ph";
        Bitmap b = pics.get(k);
        if (b != null) return b;
        b = Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888);
        android.graphics.Canvas cv = new android.graphics.Canvas(b);
        cv.drawColor(CAT_COLORS[catIndex(x.c)]);
        android.graphics.Paint pt = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        pt.setColor(Color.WHITE);
        pt.setTypeface(Typeface.DEFAULT_BOLD);
        pt.setTextAlign(android.graphics.Paint.Align.CENTER);
        pt.setTextSize(200);
        cv.drawText(x.t.substring(0, 1), 300, 270, pt);
        pics.put(k, b);
        return b;
    }

    ImageView picView(Term x, int sample, boolean crop, float radius) {
        ImageView v = new ImageView(this);
        v.setImageBitmap(pic(x, sample));
        v.setScaleType(crop ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        v.setBackground(round(SOFT, radius));
        v.setClipToOutline(true);
        v.setContentDescription(x.t);
        return v;
    }

    TextView credit(Term x) {
        if (x.pic.isEmpty()) return tv("", 11, MUT, false);
        TextView c = tv("Larawan: " + x.author + " · " + x.license + " · Wikimedia Commons", 11, MUT, false);
        c.setSingleLine(true);
        c.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return c;
    }

    View front(Term x) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(tag(x));
        l.addView(picView(x, 1, false, 20), lp(-1, 0, 1, 12));
        l.addView(credit(x), lp(-1, -2, 0, 4));
        TextView t = tv(x.t, 30, INK, true);
        t.setGravity(Gravity.CENTER);
        l.addView(t, lp(-1, -2, 0, 14));
        TextView h = tv("I-tap para baliktarin · i-swipe para lumipat", 13, MUT, false);
        h.setGravity(Gravity.CENTER);
        l.addView(h, lp(-1, -2, 0, 4));
        return l;
    }

    View back(Term x) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        sv.addView(l);
        l.addView(tag(x));
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(picView(x, 4, true, 14), new LinearLayout.LayoutParams(dp(64), dp(64)));
        TextView t = tv(x.t, 24, INK, true);
        t.setPadding(dp(10), 0, 0, 0);
        head.addView(t);
        l.addView(head, lp(-1, -2, 0, 10));
        l.addView(box("Definition", x.d, 18, true), lp(-1, -2, 0, 12));
        l.addView(box("Paliwanag", x.p, 16, false), lp(-1, -2, 0, 10));
        l.addView(picView(x, 2, false, 16), lp(-1, dp(190), 0, 12));
        l.addView(credit(x), lp(-1, -2, 0, 4));
        return sv;
    }

    View revFront(Term x) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.addView(tag(x));
        LinearLayout b = box("Anong term ito?", x.d, 20, true);
        b.setGravity(Gravity.CENTER_VERTICAL);
        l.addView(b, lp(-1, 0, 1, 12));
        TextView h = tv("Hulaan muna, saka i-tap para makita ang sagot", 13, MUT, false);
        h.setGravity(Gravity.CENTER);
        l.addView(h, lp(-1, -2, 0, 10));
        return l;
    }

    View revBack(Term x) {
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        sv.addView(l);
        l.addView(tag(x));
        l.addView(picView(x, 1, false, 20), lp(-1, dp(240), 0, 12));
        l.addView(credit(x), lp(-1, -2, 0, 4));
        TextView t = tv(x.t, 28, INK, true);
        t.setGravity(Gravity.CENTER);
        l.addView(t, lp(-1, -2, 0, 12));
        l.addView(box("Paliwanag", x.p, 16, false), lp(-1, -2, 0, 12));
        return sv;
    }

    void flip() {
        if (card == null || busy) return;
        busy = true;
        card.animate().rotationY(90).setDuration(130).setInterpolator(new DecelerateInterpolator())
                .withEndAction(new Runnable() {
            public void run() {
                flipped = !flipped;
                front.setVisibility(flipped ? View.GONE : View.VISIBLE);
                back.setVisibility(flipped ? View.VISIBLE : View.GONE);
                card.setRotationY(-90);
                card.animate().rotationY(0).setDuration(170).setInterpolator(new DecelerateInterpolator())
                        .withEndAction(new Runnable() { public void run() { busy = false; } }).start();
            }
        }).start();
    }

    /** Card that flips on tap and changes card on a sideways swipe, even over scrolling text. */
    class SwipeCard extends FrameLayout {
        final GestureDetector gd;
        SwipeCard() {
            super(MainActivity.this);
            gd = new GestureDetector(MainActivity.this, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) { flip(); return true; }
                @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                    if (a == null || b == null) return false;
                    float dx = b.getX() - a.getX(), dy = b.getY() - a.getY();
                    if (Math.abs(dx) > dp(50) && Math.abs(dx) > Math.abs(dy) * 1.5f) {
                        go(dx < 0 ? 1 : -1);
                        return true;
                    }
                    return false;
                }
            });
            setClickable(true);
        }
        @Override public boolean dispatchTouchEvent(MotionEvent ev) {
            gd.onTouchEvent(ev);
            super.dispatchTouchEvent(ev);
            return true;
        }
    }

    View message(String icon, String title, String body, String btn, final Runnable action) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER);
        l.setBackground(round(CARD, 28));
        l.setElevation(dp(6));
        l.setPadding(dp(24), dp(24), dp(24), dp(24));
        TextView i = tv(icon, 72, INK, false);
        i.setGravity(Gravity.CENTER);
        l.addView(i);
        TextView t = tv(title, 24, INK, true);
        t.setGravity(Gravity.CENTER);
        l.addView(t, lp(-1, -2, 0, 10));
        TextView b = tv(body, 16, MUT, false);
        b.setGravity(Gravity.CENTER);
        l.addView(b, lp(-1, -2, 0, 6));
        if (btn != null) {
            TextView p = pill(btn, ACC, INK);
            l.addView(p, lp(-1, dp(50), 0, 20));
            p.setOnClickListener(new View.OnClickListener() { public void onClick(View v) { action.run(); } });
        }
        return l;
    }

    // ---------- quiz ----------
    void buildQuiz() {
        List<Term> pool = inCat();
        if (qAns == null) {
            qAns = pool.get(rnd.nextInt(pool.size()));
            List<Term> wrong = new ArrayList<Term>(all);
            wrong.remove(qAns);
            Collections.shuffle(wrong, rnd);
            qOpts = new ArrayList<Term>(wrong.subList(0, 3));
            qOpts.add(qAns);
            Collections.shuffle(qOpts, rnd);
            qPick = -1;
        }
        stat1.setText("Score: " + qOk + " / " + qN);

        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 28));
        c.setPadding(dp(18), dp(18), dp(18), dp(18));
        sv.addView(c);
        c.addView(tag(qAns));
        c.addView(tv(rev ? "Anong definition ng term na ito?" : "Anong term ang tinutukoy?", 15, MUT, true), lp(-1, -2, 0, 10));
        if (rev) {
            c.addView(picView(qAns, 2, false, 18), lp(-1, dp(200), 0, 8));
            c.addView(tv(qAns.t, 26, INK, true), lp(-1, -2, 0, 8));
        }
        else { TextView q = tv(qAns.d, 19, INK, true); q.setLineSpacing(0, 1.2f); c.addView(q, lp(-1, -2, 0, 6)); }

        for (int i = 0; i < 4; i++) {
            final int idx = i;
            Term o = qOpts.get(i);
            int bg = SOFT, fg = INK;
            if (qPick >= 0) {
                if (o == qAns) { bg = OK; fg = Color.WHITE; }
                else if (i == qPick) { bg = INK; fg = Color.WHITE; }
            }
            LinearLayout b = new LinearLayout(this);
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setBackground(round(bg, 16));
            b.setPadding(dp(8), dp(8), dp(14), dp(8));
            b.setMinimumHeight(dp(60));
            if (!rev) b.addView(picView(o, 8, true, 12), new LinearLayout.LayoutParams(dp(52), dp(52)));
            TextView bt = tv(rev ? o.d : o.t, rev ? 15 : 18, fg, !rev);
            bt.setPadding(dp(rev ? 6 : 12), 0, 0, 0);
            b.addView(bt, new LinearLayout.LayoutParams(0, -2, 1));
            c.addView(b, lp(-1, -2, 0, 10));
            b.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    if (qPick >= 0) return;
                    qPick = idx; qN++;
                    if (qOpts.get(idx) == qAns) { qOk++; known.add(qAns.t); save(); }
                    redrawQuiz();
                }
            });
        }
        if (qPick >= 0) {
            boolean right = qOpts.get(qPick) == qAns;
            c.addView(box(right ? "✓ Tama!" : "✗ Mali — ang sagot ay " + qAns.t, qAns.p, 16, false), lp(-1, -2, 0, 16));
            TextView n = pill("Susunod na tanong →", ACC, INK);
            c.addView(n, lp(-1, dp(50), 0, 14));
            n.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { qAns = null; redrawQuiz(); }
            });
        }
        content.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    void redrawQuiz() {
        content.removeViewAt(content.getChildCount() - 1);
        updateStats();
        buildQuiz();
    }

    // ---------- list ----------
    void buildList() {
        stat1.setText("I-tap para buksan");
        ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        sv.addView(col);
        List<Term> c = inCat();
        LinearLayout row = null;
        for (int i = 0; i < c.size(); i++) {
            final Term x = c.get(i);
            if (i % 2 == 0) {
                row = new LinearLayout(this);
                col.addView(row, lp(-1, -2, 0, i == 0 ? 0 : 10));
            }
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(6), dp(6), dp(6), dp(10));
            GradientDrawable g = round(CARD, 18);
            if (known.contains(x.t)) g.setStroke(dp(3), OK);
            tile.setBackground(g);
            tile.addView(picView(x, 4, true, 14), new LinearLayout.LayoutParams(-1, dp(110)));
            TextView t = tv(x.t, 15, INK, true);
            t.setGravity(Gravity.CENTER);
            tile.addView(t, lp(-1, -2, 0, 4));
            LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(0, -1, 1);
            if (i % 2 == 1) l.leftMargin = dp(10);
            row.addView(tile, l);
            tile.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    onlyNew = false;
                    List<Term> d;
                    mode = 0;
                    d = deck();
                    pos = Math.max(0, d.indexOf(x));
                    flipped = false;
                    setMode(0);
                }
            });
        }
        if (c.size() % 2 == 1 && row != null) row.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        content.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
    }
}
