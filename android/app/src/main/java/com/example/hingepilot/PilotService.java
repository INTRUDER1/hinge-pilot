package com.example.hingepilot;

import android.accessibilityservice.AccessibilityService;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Floating ✨ bubble over Hinge. Tap → bottom sheet: engine chips, her vibe, opener cards.
 * "Like + type" opens the like on that prompt and fills the comment. The user taps Send. This class never presses Send.
 */
public class PilotService extends AccessibilityService {

    static final String TAG = "HingePilot";
    static final String HINGE = "co.hinge.app";
    // Safety: never click anything whose label contains these.
    static final String[] NEVER_CLICK = {"Send", "Rose", "priority", "Priority", "Boost", "Subscribe", "Upgrade"};

    // palette
    static final int PURPLE = Color.parseColor("#6A1B9A");
    static final int PURPLE_DARK = Color.parseColor("#4A148C");
    static final int PURPLE_SOFT = Color.parseColor("#F3E5F5");
    static final int INK = Color.parseColor("#1C1B1F");
    static final int MUTED = Color.parseColor("#6B6670");
    static final int LINE = Color.parseColor("#E7E0EC");
    static final int SHEET = Color.parseColor("#FFFBFE");
    static final int GOLD = Color.parseColor("#F9A825");
    static final int RED_SOFT = Color.parseColor("#FDECEA");
    static final int RED = Color.parseColor("#B3261E");

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private View bubble;
    private View sheet;
    private LinearLayout content;   // scrollable body of the sheet
    private ScrollView scroller;
    private LinearLayout chipRow;
    private TextView subtitle;
    private AiClient ai;

    private String lastName = "her";
    private List<String> lastLines = new ArrayList<>();
    private String photoNote = "";
    private boolean busy;
    private boolean chatMode;                       // true = in a chat, false = a profile (Discover / Standouts / Likes)
    private List<String> lastChat = new ArrayList<>();
    private String chatKey = "";                    // chat that lastChat belongs to
    private String profileKey = "";                 // chat whose Profile tab is in lastLines
    private String genSig = "";                     // her newest message the current replies answer
    private final java.util.Map<String, String> handled = new java.util.HashMap<>();   // chat -> her newest message already auto-answered
    private LinearLayout modeRow;

    @Override protected void onServiceConnected() {
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        ai = new AiClient(this);
        ui.post(this::watchForeground);
    }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) { }
    @Override public void onInterrupt() { }

    @Override public void onDestroy() { ui.removeCallbacksAndMessages(null); closeSheet(); hideBubble(); super.onDestroy(); }

    // ================= bubble =================

    private void watchForeground() {
        boolean hinge = hingeRoot() != null && isHingeActive();
        if (hinge && bubble == null) showBubble();
        if (!hinge && bubble != null && sheet == null) hideBubble();
        if (hinge && sheet == null && !busy && ai.autoChat()) {
            try { checkNewReply(); } catch (Exception ex) { Log.w(TAG, "auto check", ex); }
        }
        ui.postDelayed(this::watchForeground, 1500);
    }

    /** In a chat: when her newest message is one we haven't answered yet, read it and suggest replies. */
    private void checkNewReply() {
        if (!inChat()) return;
        String name = chatName();
        String newest = newestMessage(name);
        if (newest == null || newest.startsWith("You:")) return;   // nothing from her, or the user spoke last
        String key = "C:" + name;
        if (newest.equals(handled.get(key))) return;
        handled.put(key, newest);
        Log.i(TAG, "auto: new message in " + key + ": " + newest);
        answerChat(false);
    }

    private boolean isHingeActive() {
        AccessibilityNodeInfo r = getRootInActiveWindow();
        if (r == null) return sheet != null;
        String pkg = String.valueOf(r.getPackageName());
        return pkg.equals(HINGE) || pkg.equals(getPackageName());
    }

    private int dp(float v) { return Math.round(v * getResources().getDisplayMetrics().density); }

    private WindowManager.LayoutParams lp(int w, int h, boolean focusable) {
        return new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            (focusable ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT);
    }

    private void showBubble() {
        FrameLayout f = new FrameLayout(this);
        TextView t = new TextView(this);
        t.setText("✨");
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{Color.parseColor("#8E24AA"), PURPLE_DARK});
        bg.setShape(GradientDrawable.OVAL);
        bg.setStroke(dp(2), Color.WHITE);
        t.setBackground(bg);
        t.setElevation(dp(8));
        f.addView(t, new FrameLayout.LayoutParams(dp(54), dp(54), Gravity.CENTER));
        f.setPadding(dp(6), dp(6), dp(6), dp(6));
        f.setContentDescription("Hinge Pilot");

        WindowManager.LayoutParams p = lp(dp(66), dp(66), false);
        p.gravity = Gravity.TOP | Gravity.END;
        p.x = dp(2);
        p.y = getResources().getDisplayMetrics().heightPixels / 2;
        f.setOnTouchListener(new View.OnTouchListener() {
            float sy; int py; boolean moved;
            @Override public boolean onTouch(View v, MotionEvent ev) {
                switch (ev.getAction()) {
                    case MotionEvent.ACTION_DOWN: sy = ev.getRawY(); py = p.y; moved = false; t.setScaleX(0.92f); t.setScaleY(0.92f); return true;
                    case MotionEvent.ACTION_MOVE:
                        int dy = Math.round(ev.getRawY() - sy);
                        if (Math.abs(dy) > dp(6)) { moved = true; p.y = Math.max(dp(40), py + dy); wm.updateViewLayout(f, p); }
                        return true;
                    case MotionEvent.ACTION_UP: case MotionEvent.ACTION_CANCEL:
                        t.setScaleX(1f); t.setScaleY(1f);
                        if (!moved && ev.getAction() == MotionEvent.ACTION_UP) onBubble();
                        return true;
                }
                return false;
            }
        });
        bubble = f;
        wm.addView(f, p);
    }

    private void hideBubble() { if (bubble != null) { try { wm.removeView(bubble); } catch (Exception ignored) { } bubble = null; } }

    // ================= sheet =================

    private Drawable round(int fill, float radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private Drawable ripple(Drawable base) { return new RippleDrawable(ColorStateList.valueOf(Color.parseColor("#33000000")), base, null); }

    private TextView tv(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    private TextView pillButton(String s, boolean primary, View.OnClickListener l) {
        TextView b = tv(s, 14, primary ? Color.WHITE : PURPLE, true);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        b.setBackground(ripple(round(primary ? PURPLE : Color.WHITE, 22, primary ? 0 : PURPLE)));
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams wrap() { return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); }
    private LinearLayout.LayoutParams fill(int top) {
        LinearLayout.LayoutParams l = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        l.topMargin = dp(top);
        return l;
    }

    private void openSheet() {
        if (sheet != null) return;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(SHEET);
        float r = dp(26);
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        root.setBackground(bg);
        root.setElevation(dp(16));
        root.setPadding(dp(18), dp(8), dp(18), dp(10));

        // drag handle
        View handle = new View(this);
        handle.setBackground(round(Color.parseColor("#CAC4D0"), 3, 0));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(dp(38), dp(5));
        hl.gravity = Gravity.CENTER_HORIZONTAL;
        hl.bottomMargin = dp(10);
        root.addView(handle, hl);

        // header
        LinearLayout header = new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.addView(tv("✨ Hinge Pilot", 19, INK, true));
        subtitle = tv("", 13, MUTED, false);
        subtitle.setSingleLine(true);
        subtitle.setEllipsize(TextUtils.TruncateAt.END);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView refresh = tv("↻ New", 14, Color.WHITE, true);
        refresh.setGravity(Gravity.CENTER);
        refresh.setPadding(dp(12), 0, dp(12), 0);
        refresh.setBackground(ripple(round(PURPLE, 20, 0)));
        refresh.setOnClickListener(v -> { if (!busy && (!lastLines.isEmpty() || !lastChat.isEmpty())) runGenerate(true); });
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40));
        rl.rightMargin = dp(8);
        header.addView(refresh, rl);
        TextView close = tv("✕", 18, MUTED, false);
        close.setGravity(Gravity.CENTER);
        close.setBackground(ripple(round(Color.parseColor("#F1ECF4"), 20, 0)));
        close.setOnClickListener(v -> closeSheet());
        header.addView(close, new LinearLayout.LayoutParams(dp(40), dp(40)));
        root.addView(header);

        // mode buttons: Discover (openers) / Chat (replies) / Auto (answer her new messages by itself)
        modeRow = new LinearLayout(this);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        modeRow.setPadding(0, dp(10), 0, 0);
        root.addView(modeRow);
        renderModes();

        // engine chips
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chipRow = new LinearLayout(this);
        chipRow.setPadding(0, dp(10), 0, dp(6));
        hs.addView(chipRow);
        root.addView(hs);
        renderChips();

        // body
        scroller = new ScrollView(this);
        scroller.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(4), 0, dp(12));
        scroller.addView(content);
        root.addView(scroller, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        WindowManager.LayoutParams p = lp(WindowManager.LayoutParams.MATCH_PARENT,
            Math.round(getResources().getDisplayMetrics().heightPixels * 0.72f), true);
        p.gravity = Gravity.BOTTOM;
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
        p.windowAnimations = android.R.style.Animation_InputMethod;
        sheet = root;
        wm.addView(root, p);
    }

    private void closeSheet() {
        if (sheet != null) { try { wm.removeView(sheet); } catch (Exception ignored) { } sheet = null; content = null; chipRow = null; modeRow = null; }
    }

    private TextView segment(String s, boolean on, View.OnClickListener l) {
        TextView c = tv(s, 14, on ? Color.WHITE : PURPLE, true);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(12), dp(9), dp(12), dp(9));
        c.setBackground(ripple(round(on ? PURPLE : Color.WHITE, 20, on ? 0 : PURPLE)));
        c.setOnClickListener(l);
        return c;
    }

    private void renderModes() {
        if (modeRow == null) return;
        modeRow.removeAllViews();
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        l1.rightMargin = dp(6);
        modeRow.addView(segment("🔍 Discover", !chatMode, v -> {
            if (busy) return;
            if (inChat()) { toast("You're in a chat. Open a profile on Discover, or use Chat."); return; }
            chatMode = false; renderModes(); reread();
        }), l1);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        l2.rightMargin = dp(6);
        modeRow.addView(segment("💬 Chat", chatMode, v -> {
            if (busy) return;
            if (!inChat()) { toast("Open her chat first (Matches → her name), then tap Chat."); return; }
            chatMode = true; renderModes(); answerChat(true);
        }), l2);
        boolean auto = ai.autoChat();
        modeRow.addView(segment(auto ? "⚡ Auto on" : "⚡ Auto off", auto, v -> {
            ai.setAutoChat(!ai.autoChat());
            toast(ai.autoChat() ? "Auto on: new messages from her get replies automatically" : "Auto off");
            renderModes();
        }), wrap());
    }

    private void renderChips() {
        if (chipRow == null) return;
        chipRow.removeAllViews();
        String cur = ai.engine();
        for (AiClient.Engine e : ai.available()) {
            boolean on = e.id.equals(cur);
            TextView c = tv(e.label, 13, on ? Color.WHITE : INK, on);
            c.setPadding(dp(14), dp(7), dp(14), dp(7));
            c.setBackground(ripple(round(on ? PURPLE : Color.WHITE, 18, on ? 0 : LINE)));
            c.setOnClickListener(v -> {
                if (busy) return;
                ai.setEngine(e.id);
                renderChips();
                if (!lastLines.isEmpty() || (chatMode && !lastChat.isEmpty())) runGenerate();
            });
            LinearLayout.LayoutParams l = wrap();
            l.rightMargin = dp(8);
            chipRow.addView(c, l);
        }
    }

    private void setSubtitle(String s) { if (subtitle != null) subtitle.setText(s); }

    private void showLoading(String msg) {
        ui.post(() -> {
            openSheet();
            content.removeAllViews();
            LinearLayout l = new LinearLayout(this);
            l.setOrientation(LinearLayout.VERTICAL);
            l.setGravity(Gravity.CENTER_HORIZONTAL);
            l.setPadding(0, dp(48), 0, dp(48));
            ProgressBar pb = new ProgressBar(this);
            pb.setIndeterminateTintList(ColorStateList.valueOf(PURPLE));
            l.addView(pb, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView t = tv(msg, 15, MUTED, false);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, dp(14), 0, 0);
            l.addView(t);
            content.addView(l, fill(0));
        });
    }

    private void showError(String msg) {
        ui.post(() -> {
            openSheet();
            content.removeAllViews();
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(16), dp(14), dp(16), dp(14));
            card.setBackground(round(RED_SOFT, 16, 0));
            card.addView(tv("Something went wrong", 15, RED, true));
            TextView m = tv(msg, 13, INK, false);
            m.setPadding(0, dp(6), 0, dp(12));
            card.addView(m);
            card.addView(pillButton("Try again", true, v -> {
                if (chatMode && !lastChat.isEmpty()) runGenerate();
                else if (!chatMode && !lastLines.isEmpty()) runGenerate();
                else reread();
            }), wrap());
            content.addView(card, fill(8));
        });
    }

    private void showResult(AiClient.Result r) {
        openSheet();
        content.removeAllViews();
        renderModes();
        setSubtitle(lastName + "  ·  " + r.provider);

        if (!r.note.isEmpty()) {
            TextView n = tv("Switched engine: " + r.note, 12, RED, false);
            n.setPadding(dp(12), dp(8), dp(12), dp(8));
            n.setBackground(round(RED_SOFT, 12, 0));
            n.setMaxLines(3);
            n.setEllipsize(TextUtils.TruncateAt.END);
            content.addView(n, fill(4));
        }

        // vibe card
        LinearLayout vibe = new LinearLayout(this);
        vibe.setOrientation(LinearLayout.VERTICAL);
        vibe.setPadding(dp(14), dp(12), dp(14), dp(12));
        vibe.setBackground(round(PURPLE_SOFT, 16, 0));
        vibe.addView(tv(chatMode ? "WHERE IT STANDS" : "HER VIBE", 11, PURPLE, true));
        TextView vt = tv(r.vibe, 14, INK, false);
        vt.setPadding(0, dp(4), 0, 0);
        vibe.addView(vt);
        if (r.interest >= 0) {
            int lvl = Math.max(0, Math.min(10, r.interest));
            LinearLayout meter = new LinearLayout(this);
            meter.setGravity(Gravity.CENTER_VERTICAL);
            meter.setPadding(0, dp(10), 0, 0);
            meter.addView(tv("Interest " + lvl + "/10  ", 12, PURPLE, true));
            FrameLayout bar = new FrameLayout(this);
            bar.setBackground(round(Color.WHITE, 4, 0));
            View fillBar = new View(this);
            int col = lvl >= 7 ? Color.parseColor("#2E7D32") : lvl >= 4 ? GOLD : RED;
            fillBar.setBackground(round(col, 4, 0));
            bar.addView(fillBar, new FrameLayout.LayoutParams(0, dp(8)));
            meter.addView(bar, new LinearLayout.LayoutParams(0, dp(8), 1));
            bar.post(() -> { ViewGroup.LayoutParams l = fillBar.getLayoutParams(); l.width = bar.getWidth() * lvl / 10; fillBar.setLayoutParams(l); });
            vibe.addView(meter);
        }
        if (!r.tip.isEmpty()) {
            TextView tip = tv("💡 " + r.tip, 13, INK, false);
            tip.setPadding(0, dp(10), 0, 0);
            vibe.addView(tip);
        }
        content.addView(vibe, fill(8));

        // best first
        List<Integer> order = new ArrayList<>();
        if (r.best >= 0 && r.best < r.openers.size()) order.add(r.best);
        for (int i = 0; i < r.openers.size(); i++) if (i != r.best) order.add(i);
        for (int i : order) content.addView(openerCard(r.openers.get(i), i == r.best), fill(12));

        // photo note + regenerate
        content.addView(tv(chatMode ? "Add context (optional)" : "Make it about a photo", 13, INK, true), fill(20));
        EditText note = new EditText(this);
        note.setHint(chatMode ? "e.g. she sent a voice note saying..., I want to ask her out" : "e.g. curly hair, big smile, red saree");
        note.setText(photoNote);
        note.setTextSize(14);
        note.setSingleLine(true);
        note.setPadding(dp(14), dp(12), dp(14), dp(12));
        note.setBackground(round(Color.WHITE, 14, LINE));
        content.addView(note, fill(6));
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.addView(pillButton("↻  Regenerate", true, v -> { photoNote = note.getText().toString().trim(); runGenerate(true); }), wrap());
        LinearLayout.LayoutParams rr = wrap();
        rr.leftMargin = dp(8);
        row.addView(pillButton("Re-read screen", false, v -> { if (!busy) reread(); }), rr);
        TextView spend = tv("   " + ai.spendLine(), 11, MUTED, false);
        row.addView(spend);
        content.addView(row, fill(10));

        scroller.post(() -> scroller.scrollTo(0, 0));
    }

    private View openerCard(AiClient.Opener o, boolean best) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(14));
        card.setBackground(round(Color.WHITE, 18, best ? PURPLE : LINE));
        card.setElevation(dp(best ? 3 : 1));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (best) {
            TextView b = tv("⭐ BEST", 11, Color.WHITE, true);
            b.setPadding(dp(8), dp(3), dp(8), dp(3));
            b.setBackground(round(GOLD, 10, 0));
            LinearLayout.LayoutParams bl = wrap();
            bl.rightMargin = dp(8);
            top.addView(b, bl);
        }
        String tgt = chatMode ? "↩ reply" : "photo".equalsIgnoreCase(o.target) ? "📷 on a photo" : "💬 on “" + o.target + "”";
        if ("all".equals(ai.engine()) && !o.provider.isEmpty()) tgt = o.provider + "  ·  " + tgt;
        TextView where = tv(tgt, 12, PURPLE, false);
        where.setSingleLine(true);
        where.setEllipsize(TextUtils.TruncateAt.END);
        if (!o.style.isEmpty()) {
            String st = o.style.toLowerCase();
            String emoji = st.startsWith("flirt") ? "😏 " : st.startsWith("roman") ? "🌹 " : st.startsWith("chees") ? "🧀 " : "😜 ";
            TextView s = tv(emoji + st, 11, PURPLE_DARK, true);
            s.setPadding(dp(8), dp(3), dp(8), dp(3));
            s.setBackground(round(PURPLE_SOFT, 10, 0));
            LinearLayout.LayoutParams sl = wrap();
            sl.rightMargin = dp(8);
            top.addView(s, sl);
        }
        top.addView(where, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(top);

        TextView text = tv(o.text, 16.5f, INK, false);
        text.setPadding(0, dp(8), 0, dp(4));
        card.addView(text);
        if (!o.why.isEmpty()) card.addView(tv(o.why, 12.5f, MUTED, false));

        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(0, dp(12), 0, 0);
        TextView act = chatMode
            ? pillButton("✍  Type reply", true, v -> { ai.remember(o.text); closeSheet(); new Thread(() -> typeReply(o.text)).start(); })
            : pillButton("❤  Like + type", true, v -> { ai.remember(o.text); closeSheet(); new Thread(() -> likeAndType(o)).start(); });
        btns.addView(act, wrap());
        LinearLayout.LayoutParams cl = wrap();
        cl.leftMargin = dp(8);
        btns.addView(pillButton("Copy", false, v -> { ai.remember(o.text); copy(o.text); toast("Copied"); }), cl);
        card.addView(btns);
        return card;
    }

    // ================= flow =================

    private boolean inChat() {
        for (AccessibilityNodeInfo n : nodes()) {
            String s = label(n);
            if (n.isEditable() || s.equals("Send a message") || s.equals("Record voice note")) return true;
        }
        return false;
    }

    // ---- cache: read each profile / chat once ----
    private String lastKey = "";
    private AiClient.Result lastResult;

    /** Who is on screen right now: "P:<name>" for a profile, "C:<name>" for a chat, "" if unknown. */
    private String screenKey() {
        if (inChat()) return "C:" + chatName();
        for (AccessibilityNodeInfo n : nodes()) {
            String s = label(n);
            if (s.startsWith("Skip ")) return "P:" + s.substring(5).trim();
        }
        return "";
    }

    /** Her name in the chat header ("S, Verified", or a plain title for unverified people). */
    private String chatName() {
        List<AccessibilityNodeInfo> ns = nodes();
        for (AccessibilityNodeInfo n : ns) {
            String s = label(n);
            if (s.endsWith(", Verified")) return s.substring(0, s.length() - ", Verified".length()).trim();
        }
        int h = getResources().getDisplayMetrics().heightPixels;
        for (AccessibilityNodeInfo n : ns) {
            String s = label(n);
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.bottom < h * 0.1 && !s.isEmpty() && !CHAT_JUNK.contains(s) && s.length() <= 30) return s;
        }
        for (AccessibilityNodeInfo n : ns) {
            String s = label(n);
            int c = s.indexOf(':');
            if (c > 0 && c <= 30 && !s.startsWith("You:")) return s.substring(0, c).trim();
        }
        return "?";
    }

    /** The lowest message bubble on screen = the newest one ("S: hi" or "You: hey"). */
    private String newestMessage(String name) {
        AccessibilityNodeInfo sc = scrollerNode();
        Rect scr = new Rect();
        if (sc != null) sc.getBoundsInScreen(scr);
        String best = null; int bottom = -1;
        for (AccessibilityNodeInfo n : nodes()) {
            String s = label(n);
            String[] m = Prompts.message(name, s);   // also understands quoted replies
            if (m == null) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (sc != null && (r.top < scr.top - 5 || r.bottom > scr.bottom + 5)) continue;
            if (r.bottom > bottom) { bottom = r.bottom; best = m[0] + ": " + m[1]; }
        }
        return best;
    }

    private void onBubble() {
        if (sheet != null) { closeSheet(); return; }
        if (busy) return;
        if (inChat()) {
            // Chat: reuse the saved replies only if she hasn't sent anything new since.
            String key = "C:" + chatName();
            String newest = newestMessage(chatName());
            if (lastResult != null && chatMode && key.equals(lastKey) && String.valueOf(newest).equals(genSig)) {
                openSheet(); showResult(lastResult); return;
            }
            answerChat(false);
            return;
        }
        String key = screenKey();
        // Same profile as last time (or a like box covering it): show the saved openers, don't re-read.
        if (lastResult != null && !chatMode && (key.equals(lastKey) || key.isEmpty())) {
            openSheet();
            showResult(lastResult);
            return;
        }
        reread();
    }

    /**
     * Chat mode: read the conversation and write replies.
     * full = scroll the whole chat again; otherwise, if this chat was read before, only the visible new messages are added.
     */
    private void answerChat(boolean full) {
        if (busy) return;
        busy = true;
        chatMode = true;
        photoNote = "";
        lastResult = null;
        String name = chatName();
        String key = "C:" + name;
        lastKey = key;
        handled.put(key, String.valueOf(newestMessage(name)));
        openSheet();
        renderModes();
        setSubtitle("Reading the chat...");
        showLoading("Reading the chat with " + name + "...");
        new Thread(() -> {
            try {
                boolean quick = !full && key.equals(chatKey) && !lastChat.isEmpty() && quickUpdate(name);
                if (!quick) readChat();
                if (lastChat.isEmpty()) { busy = false; showError("Couldn't read this chat."); return; }
                chatKey = key;
                if (!key.equals(profileKey) || lastLines.isEmpty()) {
                    showLoading("Reading her profile too...");
                    readProfileFromChat();
                    profileKey = key;
                }
                if (!"?".equals(name)) lastName = name;
                genSig = String.valueOf(newestMessage(name));
                busy = false;
                runGenerate();
            } catch (Exception ex) { busy = false; showError(String.valueOf(ex.getMessage())); }
        }).start();
    }

    /** Adds what's on screen to the saved chat without scrolling. False if it doesn't line up (then read it all). */
    private boolean quickUpdate(String name) {
        List<String> page = chatPage(name);
        if (page.isEmpty()) return false;
        if (java.util.Collections.indexOfSubList(lastChat, page) >= 0) return true;
        for (int i = Math.min(lastChat.size(), page.size()); i > 0; i--) {
            if (lastChat.subList(lastChat.size() - i, lastChat.size()).equals(page.subList(0, i))) {
                lastChat.addAll(page.subList(i, page.size()));
                return true;
            }
        }
        return false;
    }

    /** Fresh read of whatever is on screen. */
    private void reread() {
        if (inChat()) { answerChat(true); return; }
        photoNote = "";
        lastResult = null;
        lastKey = screenKey();
        chatMode = false;
        profileKey = "";   // lastLines now holds a Discover profile, not a chat's
        openSheet();
        renderModes();
        setSubtitle("Reading profile...");
        showLoading("Reading her profile...");
        busy = true;
        new Thread(() -> {
            try {
                readProfile();
                if (lastLines.isEmpty()) { busy = false; showError("Couldn't read a profile. Open one on Discover or Standouts first."); return; }
                busy = false;
                runGenerate();
            } catch (Exception ex) { busy = false; showError(String.valueOf(ex.getMessage())); }
        }).start();
    }

    private void runGenerate() { runGenerate(false); }

    /** fresh = "give me a different set": the openers already shown are sent as "don't repeat these". */
    private void runGenerate(boolean fresh) {
        if (busy) return;
        busy = true;
        List<String> avoid = new ArrayList<>();
        if (fresh && lastResult != null) for (AiClient.Opener o : lastResult.openers) avoid.add(o.text);
        ui.post(() -> setSubtitle(lastName + "  ·  " + AiClient.label(ai.engine())));
        showLoading(fresh ? "Getting a fresh set for " + lastName + "..."
            : (chatMode ? "Reading the vibe and writing replies for " : "Writing openers for ") + lastName + "...");
        new Thread(() -> {
            try {
                AiClient.Result r = chatMode
                    ? ai.generateReplies(lastName, lastChat, lastLines, photoNote, avoid)
                    : ai.generateOpeners(lastName, lastLines, photoNote, avoid);
                ui.post(() -> { busy = false; lastResult = r; showResult(r); });
            } catch (Exception ex) {
                busy = false;
                showError(String.valueOf(ex.getMessage()));
            }
        }).start();
    }

    // ================= reading the screen =================

    private void collect(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out) {
        if (n == null) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) collect(n.getChild(i), out);
    }

    /** Hinge's own window, even while our sheet is on top. */
    private AccessibilityNodeInfo hingeRoot() {
        try {
            for (AccessibilityWindowInfo w : getWindows()) {
                if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
                AccessibilityNodeInfo r = w.getRoot();
                if (r != null && HINGE.contentEquals(String.valueOf(r.getPackageName()))) return r;
            }
        } catch (Exception ignored) { }
        return null;
    }

    private List<AccessibilityNodeInfo> nodes() {
        List<AccessibilityNodeInfo> out = new ArrayList<>();
        collect(hingeRoot(), out);
        return out;
    }

    static String label(AccessibilityNodeInfo n) {
        CharSequence t = n.getText();
        if (t != null && t.length() > 0) return t.toString().trim();
        CharSequence d = n.getContentDescription();
        return d == null ? "" : d.toString().trim();
    }

    private AccessibilityNodeInfo scrollerNode() {
        AccessibilityNodeInfo best = null; int area = 0;
        for (AccessibilityNodeInfo n : nodes()) {
            if (!n.isScrollable()) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.width() * r.height() > area) { area = r.width() * r.height(); best = n; }
        }
        return best;
    }

    private boolean scroll(boolean forward) {
        AccessibilityNodeInfo s = scrollerNode();
        if (s == null) return false;
        boolean ok = s.performAction(forward ? AccessibilityNodeInfo.ACTION_SCROLL_FORWARD : AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD);
        sleep(700);
        return ok;
    }

    private void toTop() { for (int i = 0; i < 15 && scroll(false); i++) { } }

    private static boolean junk(String s) {
        return s.isEmpty() || s.startsWith("Like ") || s.startsWith("Skip ") || s.startsWith("Undo") || s.equals("Show caption")
            || s.equals("Hide caption") || s.matches("^(Discover|Standouts|Likes You|Profile Hub|Matches.*|More|Dating preferences|Unmute video|Benefits|With HingeX.*|.*filter.*)$");
    }

    private void readProfile() {
        toTop();
        Set<String> seen = new LinkedHashSet<>();
        String name = null;
        for (int page = 0; page < 14; page++) {
            int before = seen.size();
            for (AccessibilityNodeInfo n : nodes()) {
                String s = label(n);
                if (s.equals("Show caption")) { click(n); sleep(500); }
                if (s.startsWith("Skip ") && name == null) name = s.substring(5).trim();
                if (!junk(s)) seen.add(s);
            }
            if (!scroll(true) || (seen.size() == before && page > 1)) break;
        }
        for (AccessibilityNodeInfo n : nodes()) { String s = label(n); if (!junk(s)) seen.add(s); }
        toTop();
        for (String s : seen) if (s.matches("(?s).{1,40}[’']s photo")) { name = s.substring(0, s.length() - 8).trim(); break; }
        lastName = name == null ? "her" : name;
        lastLines = new ArrayList<>(seen);
        Log.i(TAG, "read " + lastName + ": " + lastLines.size() + " lines");
    }

    // ================= chats =================

    private static final Set<String> CHAT_JUNK = new java.util.HashSet<>(java.util.Arrays.asList(
        "Back", "More", "Verified", "Signals", "Chat", "Profile", "Record voice note", "Send a message", "Sent", "Delivered",
        "Seen", "Play recording", "Pause recording", "1 times speed", "Press and hold to reply or react", "Dismiss", "❤️", "❤"));

    /** Visible messages, top of the screen first (= oldest first). Hinge's tree lists them newest-first, so sort by position. */
    private List<String> chatPage(String name) {
        Rect scr = new Rect();
        AccessibilityNodeInfo s = scrollerNode();
        if (s != null) s.getBoundsInScreen(scr);
        List<Object[]> items = new ArrayList<>();   // {top, label}
        for (AccessibilityNodeInfo n : nodes()) {
            String l = label(n);
            if (l.isEmpty() || CHAT_JUNK.contains(l) || l.endsWith(", Verified") || (name != null && l.equals(name))) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (s != null && (r.top < scr.top - 5 || r.bottom > scr.bottom + 5)) continue;   // header / input bar
            boolean dup = false;   // same text from a parent and its child
            for (Object[] it : items) if (it[1].equals(l) && Math.abs((Integer) it[0] - r.top) < 40) { dup = true; break; }
            if (!dup) items.add(new Object[]{r.top, l});
        }
        items.sort((a, b) -> Integer.compare((Integer) a[0], (Integer) b[0]));
        List<String> out = new ArrayList<>();
        for (Object[] it : items) out.add((String) it[1]);
        return out;
    }

    private static void mergePage(List<String> seq, List<String> page) {
        int k = 0;
        for (int i = Math.min(seq.size(), page.size()); i > 0; i--)
            if (seq.subList(seq.size() - i, seq.size()).equals(page.subList(0, i))) { k = i; break; }
        seq.addAll(page.subList(k, page.size()));
    }

    /** Reads the whole conversation, oldest first. */
    private void readChat() {
        String name = chatName();
        if ("?".equals(name)) name = null;
        List<String> newest = chatPage(name);
        // phase 1: go to one end of the conversation
        List<String> prev = null;
        for (int i = 0; i < 80; i++) {
            if (!scroll(false)) break;
            List<String> pg = chatPage(name);
            if (pg.equals(prev)) break;
            prev = pg;
        }
        // phase 2: walk to the other end, collecting pages
        List<List<String>> pages = new ArrayList<>();
        pages.add(chatPage(name));
        for (int i = 0; i < 80; i++) {
            if (!scroll(true)) break;
            List<String> pg = chatPage(name);
            if (pg.equals(pages.get(pages.size() - 1))) break;
            pages.add(pg);
        }
        // if we walked away from the newest messages, the pages are newest-first: flip them
        boolean reversed = pages.size() > 1 && pages.get(0).equals(newest);
        if (reversed) java.util.Collections.reverse(pages);
        List<String> seq = new ArrayList<>();
        for (List<String> pg : pages) mergePage(seq, pg);
        // leave the chat on the newest messages (phase 2 ended on the oldest ones if reversed)
        if (reversed) for (int i = 0; i < 80; i++) if (!scroll(false)) break;
        if (name == null) {
            for (String l : seq) { int c = l.indexOf(':'); if (c > 0 && !l.startsWith("You")) { name = l.substring(0, c).trim(); break; } }
        }
        lastName = name == null ? "her" : name;
        lastChat = seq;
        Log.i(TAG, "chat " + lastName + ": " + seq.size() + " lines, " + pages.size() + " pages");
    }

    private AccessibilityNodeInfo byLabel(String want) {
        for (AccessibilityNodeInfo n : nodes()) if (label(n).equals(want)) return n;
        return null;
    }

    /** Opens the Profile tab inside the chat, reads it, then goes back to Chat. */
    private void readProfileFromChat() {
        String keep = lastName;
        lastLines = new ArrayList<>();
        AccessibilityNodeInfo tab = byLabel("Profile");
        if (tab == null || !click(tab)) return;
        sleep(1500);
        readProfile();
        lastName = keep;
        AccessibilityNodeInfo chat = byLabel("Chat");
        if (chat != null) click(chat);
        sleep(1000);
    }

    /** Puts the reply in the message box. The user taps Send. */
    private void typeReply(String text) {
        copyNow(text);
        sleep(700);   // let our sheet window go away so Hinge gets focus back
        if (fillBox(text)) toast("Typed ✔ Check it, then tap Send yourself.");
        else toast("Couldn't type it. Reply is copied: long-press the message box → Paste.");
    }

    /** Hinge's message box: the EditText under the chat, lowest one on screen. */
    private AccessibilityNodeInfo messageBox() {
        AccessibilityNodeInfo best = null; int bottom = -1;
        for (AccessibilityNodeInfo n : nodes()) {
            boolean edit = n.isEditable() || String.valueOf(n.getClassName()).endsWith("EditText");
            if (!edit) continue;
            Rect r = new Rect(); n.getBoundsInScreen(r);
            if (r.bottom > bottom) { bottom = r.bottom; best = n; }
        }
        return best;
    }

    private boolean boxHas(String text) {
        AccessibilityNodeInfo b = messageBox();
        if (b == null) return false;
        b.refresh();
        CharSequence t = b.getText();
        String want = text.length() > 20 ? text.substring(0, 20) : text;
        return t != null && t.toString().contains(want);
    }

    /**
     * Fills the message box. Acts on the EditText node directly (not via click(), whose safety list
     * blocks anything near the "Send a message" placeholder). Checks the text really landed, then falls back to paste.
     * Never presses Send.
     */
    private boolean fillBox(String text) {
        for (int attempt = 0; attempt < 3; attempt++) {
            AccessibilityNodeInfo box = messageBox();
            if (box == null) { sleep(600); continue; }
            box.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            box.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
            sleep(500);
            box = messageBox();
            if (box == null) continue;
            Bundle args = new Bundle();
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text);
            boolean set = box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
            sleep(400);
            Log.i(TAG, "fillBox attempt " + attempt + " set=" + set);
            if (boxHas(text)) return true;
            box = messageBox();
            if (box != null) {
                boolean pasted = box.performAction(AccessibilityNodeInfo.ACTION_PASTE);
                sleep(400);
                Log.i(TAG, "fillBox paste=" + pasted);
                if (boxHas(text)) return true;
            }
            sleep(500);
        }
        return false;
    }

    // ================= acting (only after the user tapped "Like + type") =================

    private boolean click(AccessibilityNodeInfo n) {
        for (AccessibilityNodeInfo x = n; x != null; x = x.getParent()) {
            String l = label(x);
            for (String bad : NEVER_CLICK) if (l.contains(bad)) return false;
            if (x.isClickable()) return x.performAction(AccessibilityNodeInfo.ACTION_CLICK);
        }
        return false;
    }

    private static boolean isLikeButton(String s) {
        return s.equals("Like prompt") || s.equals("Like photo") || s.equals("Like photo prompt") || s.equals("Like video");
    }

    private AccessibilityNodeInfo findLike(String target) {
        String t = target.toLowerCase();
        String key = t.length() > 40 ? t.substring(0, 40) : t;
        toTop();
        for (int page = 0; page < 14; page++) {
            List<AccessibilityNodeInfo> ns = nodes();
            for (int i = 0; i < ns.size(); i++) {
                String s = label(ns.get(i));
                boolean hit = t.equals("photo")
                    ? (s.endsWith("photo") && !s.startsWith("Like"))
                    : ((s.startsWith("Prompt") || s.startsWith("Photo prompt")) && s.toLowerCase().contains(key));
                if (!hit) continue;
                for (int j = i + 1; j < Math.min(ns.size(), i + 10); j++)
                    if (isLikeButton(label(ns.get(j)))) return ns.get(j);
            }
            if (!scroll(true)) break;
        }
        return null;
    }

    private void likeAndType(AiClient.Opener o) {
        copy(o.text);   // always on the clipboard as a backup
        Log.i(TAG, "likeAndType target=" + o.target);
        AccessibilityNodeInfo like = findLike(o.target);
        Log.i(TAG, "like node=" + (like == null ? "null" : label(like)));
        if (like == null || !click(like)) { toast("Couldn't find that prompt. Opener copied — paste it yourself."); return; }
        sleep(1500);
        for (AccessibilityNodeInfo n : nodes()) {
            String s = label(n);
            if (s.equals("Edit comment") || s.startsWith("Add a comment")) { Log.i(TAG, "opening comment box: " + s); click(n); sleep(900); break; }
        }
        for (AccessibilityNodeInfo n : nodes()) {
            String s = label(n);
            if (!s.isEmpty()) Log.i(TAG, "after-like node: " + n.getClassName() + " | " + s + " | editable=" + n.isEditable() + " clickable=" + n.isClickable());
        }
        AccessibilityNodeInfo edit = null;
        for (AccessibilityNodeInfo n : nodes()) if (n.isEditable()) { edit = n; break; }
        if (edit == null) { toast("Like is open. Couldn't type — opener copied, long-press the comment box → Paste, then tap Send."); return; }
        edit.performAction(AccessibilityNodeInfo.ACTION_FOCUS);
        Bundle args = new Bundle();
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, o.text);
        boolean ok = edit.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args);
        toast(ok ? "Typed ✔ Check it, then tap Send yourself." : "Couldn't type — opener copied, paste it, then tap Send.");
    }

    // ================= helpers =================

    private void copy(String s) {
        ui.post(() -> ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("opener", s)));
    }

    /** Clipboard set before returning (paste fallbacks need it there already). */
    private void copyNow(String s) {
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        ui.post(() -> {
            try { ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("reply", s)); }
            finally { done.countDown(); }
        });
        try { done.await(2, java.util.concurrent.TimeUnit.SECONDS); } catch (InterruptedException ignored) { }
    }

    private void toast(String s) { Log.i(TAG, "toast: " + s); ui.post(() -> Toast.makeText(this, s, Toast.LENGTH_LONG).show()); }

    private static void sleep(long ms) { try { Thread.sleep(ms); } catch (InterruptedException ignored) { } }
}
