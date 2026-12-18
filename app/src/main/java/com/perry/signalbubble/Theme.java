package com.perry.signalbubble;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;
import java.util.Locale;
import java.util.Map;

/** Look of the app: a candle-clock instrument. One violet night base, and three signal colours that always mean the same thing:
 *  teal = up / done, coral = down / problem, amber = time pressure and caution. Numbers and calls use Chakra Petch. */
public final class Theme {
    public static final int NIGHT = 0xFF17142B;   // screen and panel base
    public static final int SURFACE = 0xFF221E3B; // raised blocks
    public static final int LINE = 0xFF3A3360;    // hairlines, empty dial track
    public static final int PAPER = 0xFFEEEBF8;   // main text
    public static final int HAZE = 0xFFA59FC4;    // secondary text
    public static final int RISE = 0xFF39D5C3;    // BUY, done, good
    public static final int FALL = 0xFFFF7A66;    // SELL, error, below break-even
    public static final int CLOCK = 0xFFF7B547;   // countdowns and cautions
    public static final int INK = 0xFF0F0C1F;     // text on filled teal/amber buttons

    private static Typeface medium, bold;
    public static Typeface display(Context c, boolean heavy) {
        try {
            if (heavy) { if (bold == null) bold = Typeface.createFromAsset(c.getAssets(), "fonts/ChakraPetch-Bold.ttf"); return bold; }
            if (medium == null) medium = Typeface.createFromAsset(c.getAssets(), "fonts/ChakraPetch-Medium.ttf"); return medium;
        } catch (RuntimeException e) { return heavy ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT; }
    }

    public static int dp(Context c, float v) { return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()); }
    public static int alpha(int color, float a) { return (Math.round(a * 255) << 24) | (color & 0x00FFFFFF); }

    public static GradientDrawable fill(Context c, int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(c, radiusDp)); return g;
    }
    public static GradientDrawable outline(Context c, int stroke, int fillColor, float radiusDp) {
        GradientDrawable g = fill(c, fillColor, radiusDp); g.setStroke(dp(c, 1.5f), stroke); return g;
    }

    public static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c); t.setText(s); t.setTextSize(sp); t.setTextColor(color); t.setLineSpacing(0, 1.15f); return t;
    }
    public static TextView title(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color); t.setTypeface(display(c, true)); t.setLineSpacing(0, 1f); return t;
    }

    /** Filled button for the one main action in a block; outlined for the rest. */
    public static Button button(Context c, String s, boolean primary, View.OnClickListener l) {
        Button b = new Button(c); b.setText(s); b.setAllCaps(false); b.setTextSize(15); b.setTypeface(display(c, true));
        b.setStateListAnimator(null); b.setMinHeight(dp(c, 46)); b.setMinimumHeight(dp(c, 46));
        b.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        if (primary) { b.setTextColor(INK); b.setBackground(fill(c, RISE, 10)); }
        else { b.setTextColor(PAPER); b.setBackground(outline(c, LINE, NIGHT, 10)); }
        b.setOnClickListener(l); return b;
    }

    /** Amber caution line: a stripe on the left, not a filled box, so it reads as a note beside the content. */
    public static TextView caution(Context c, String s, float sp) {
        TextView t = text(c, s, sp, PAPER);
        GradientDrawable stripe = new GradientDrawable(); stripe.setColor(alpha(CLOCK, 0.10f));
        android.graphics.drawable.LayerDrawable ld = new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{stripe, solid(CLOCK)});
        ld.setLayerWidth(1, dp(c, 3)); ld.setLayerGravity(1, android.view.Gravity.START | android.view.Gravity.FILL_VERTICAL);
        t.setBackground(ld); t.setPadding(dp(c, 14), dp(c, 10), dp(c, 12), dp(c, 10));
        return t;
    }
    private static GradientDrawable solid(int color) { GradientDrawable g = new GradientDrawable(); g.setColor(color); return g; }

    /** Seconds until the current 5-minute candle closes. */
    public static long secondsToClose(long now) { long next = (now / 300000 + 1) * 300000; return (next - now + 999) / 1000; }
    public static String mmss(long s) { return String.format(Locale.US, "%d:%02d", s / 60, s % 60); }

    // ---------------------------------------------------------------- candle dial
    /** The app's signature: a dial for the 5-minute candle. Five ticks mark the minutes, the arc fills as the candle runs,
     *  and the centre counts down to the close. During a live call the arc turns teal (BUY) or coral (SELL) and drains
     *  over the 60-second entry window instead. */
    public static class Dial extends View {
        final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG), arc = new Paint(Paint.ANTI_ALIAS_FLAG), tick = new Paint(Paint.ANTI_ALIAS_FLAG),
                face = new Paint(Paint.ANTI_ALIAS_FLAG), num = new Paint(Paint.ANTI_ALIAS_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG),
                arrow = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF box = new RectF(); final Path tri = new Path();
        public boolean watching, showDot = true; public int dir; public long deadline; // dir: 1 BUY, -1 SELL, 0 none
        public Dial(Context c) {
            super(c);
            face.setColor(NIGHT);
            track.setStyle(Paint.Style.STROKE); track.setColor(LINE);
            arc.setStyle(Paint.Style.STROKE); arc.setStrokeCap(Paint.Cap.ROUND);
            tick.setColor(HAZE); tick.setStrokeCap(Paint.Cap.ROUND);
            num.setTypeface(display(c, true)); num.setTextAlign(Paint.Align.CENTER); num.setColor(PAPER);
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), r = Math.min(w, h) / 2f, cx = w / 2, cy = h / 2;
            float sw = r * 0.13f, rr = r - sw / 2 - r * 0.04f;
            c.drawCircle(cx, cy, r * 0.98f, face);
            box.set(cx - rr, cy - rr, cx + rr, cy + rr);
            track.setStrokeWidth(sw); arc.setStrokeWidth(sw); c.drawArc(box, 0, 360, false, track);
            long now = System.currentTimeMillis();
            long left = dir != 0 && deadline > now ? (deadline - now + 999) / 1000 : -1;
            if (left > 0) {
                arc.setColor(dir > 0 ? RISE : FALL);
                c.drawArc(box, -90, 360f * left / 60f, false, arc);
            } else {
                arc.setColor(CLOCK);
                float done = (now % 300000) / 300000f;
                c.drawArc(box, -90, Math.max(2f, 360f * done), false, arc);
                tick.setStrokeWidth(r * 0.05f);
                for (int i = 0; i < 5; i++) {
                    double a = Math.toRadians(-90 + i * 72);
                    float x = cx + (float) Math.cos(a) * rr, y = cy + (float) Math.sin(a) * rr;
                    c.drawPoint(x, y, tick);
                }
            }
            if (left > 0) {
                float s = r * 0.24f, ty = cy - r * 0.22f;
                tri.reset();
                if (dir > 0) { tri.moveTo(cx, ty - s * 0.7f); tri.lineTo(cx + s, ty + s * 0.5f); tri.lineTo(cx - s, ty + s * 0.5f); }
                else { tri.moveTo(cx, ty + s * 0.7f); tri.lineTo(cx + s, ty - s * 0.5f); tri.lineTo(cx - s, ty - s * 0.5f); }
                tri.close(); arrow.setColor(dir > 0 ? RISE : FALL); c.drawPath(tri, arrow);
                num.setTextSize(r * 0.42f); num.setColor(PAPER);
                c.drawText(left + "s", cx, cy + r * 0.42f, num);
            } else {
                num.setTextSize(r * 0.40f); num.setColor(PAPER);
                c.drawText(mmss(secondsToClose(now)), cx, cy + r * 0.14f, num);
            }
            if (showDot) {
                dot.setColor(watching ? RISE : LINE);
                c.drawCircle(w - r * 0.2f, r * 0.2f, r * 0.15f, dot);
            }
        }
    }

    // ---------------------------------------------------------------- entry window bar
    /** Horizontal bar that drains over the 60-second entry window. */
    public static class WindowBar extends View {
        final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG), fg = new Paint(Paint.ANTI_ALIAS_FLAG); final RectF r = new RectF();
        public long deadline; public int color = CLOCK;
        public WindowBar(Context c) { super(c); bg.setColor(alpha(PAPER, 0.12f)); }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), rad = h / 2;
            r.set(0, 0, w, h); c.drawRoundRect(r, rad, rad, bg);
            long left = Math.max(0, deadline - System.currentTimeMillis());
            float f = Math.min(1f, left / 60000f);
            if (f > 0) { fg.setColor(color); r.set(0, 0, Math.max(h, w * f), h); c.drawRoundRect(r, rad, rad, fg); }
        }
    }

    // ---------------------------------------------------------------- per-pair results
    /** One bar per pair: wins out of graded, with the 55.6% break-even line drawn across all bars. */
    public static class PairBars extends View {
        final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG), val = new Paint(Paint.ANTI_ALIAS_FLAG), bar = new Paint(Paint.ANTI_ALIAS_FLAG),
                bg = new Paint(Paint.ANTI_ALIAS_FLAG), even = new Paint(Paint.ANTI_ALIAS_FLAG), small = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF(); Map<String, int[]> data;
        final int rowH, labelW, valW;
        public PairBars(Context c) {
            super(c);
            rowH = dp(c, 30); labelW = dp(c, 78); valW = dp(c, 96);
            label.setTypeface(display(c, false)); label.setTextSize(dp(c, 13)); label.setColor(PAPER);
            val.setTypeface(display(c, true)); val.setTextSize(dp(c, 13)); val.setColor(PAPER); val.setTextAlign(Paint.Align.RIGHT);
            small.setTextSize(dp(c, 11)); small.setColor(CLOCK);
            bg.setColor(alpha(PAPER, 0.08f)); even.setColor(CLOCK); even.setStrokeWidth(dp(c, 1.5f));
            setContentDescription("Win rate per pair");
        }
        public void set(Map<String, int[]> d) {
            data = d; requestLayout(); invalidate();
            StringBuilder sb = new StringBuilder("Win rate per pair. ");
            for (Map.Entry<String, int[]> e : d.entrySet()) sb.append(e.getKey()).append(' ').append(e.getValue()[0]).append(" of ").append(e.getValue()[1]).append(". ");
            setContentDescription(sb);
        }
        @Override protected void onMeasure(int ws, int hs) {
            int n = data == null ? 0 : data.size();
            setMeasuredDimension(MeasureSpec.getSize(ws), n == 0 ? 0 : n * rowH + dp(getContext(), 22));
        }
        @Override protected void onDraw(Canvas c) {
            if (data == null || data.isEmpty()) return;
            float w = getWidth(), x0 = labelW, x1 = w - valW, bh = dp(getContext(), 10);
            int i = 0;
            for (Map.Entry<String, int[]> e : data.entrySet()) {
                float y = i * rowH + rowH / 2f; int wins = e.getValue()[0], n = e.getValue()[1];
                c.drawText(e.getKey(), 0, y + label.getTextSize() * 0.35f, label);
                r.set(x0, y - bh / 2, x1, y + bh / 2); c.drawRoundRect(r, bh / 2, bh / 2, bg);
                float f = n == 0 ? 0 : (float) wins / n;
                bar.setColor(9L * wins < 5L * n ? FALL : RISE);
                if (f > 0) { r.set(x0, y - bh / 2, x0 + Math.max(bh, (x1 - x0) * f), y + bh / 2); c.drawRoundRect(r, bh / 2, bh / 2, bar); }
                c.drawText(Math.round(100f * f) + "%  " + wins + "/" + n, w, y + val.getTextSize() * 0.35f, val);
                i++;
            }
            float bx = x0 + (x1 - x0) * (1 / 1.8f), bottom = i * rowH;
            c.drawLine(bx, 0, bx, bottom, even);
            small.setTextAlign(Paint.Align.CENTER);
            c.drawText("break-even 55.6%", bx, bottom + dp(getContext(), 15), small);
        }
    }

    private Theme() {}
}
