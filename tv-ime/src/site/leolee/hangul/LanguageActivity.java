package site.leolee.hangul;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.content.res.ColorStateList;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

/** 选韩语还是中文：每次开机先出来一次，桌面图标也能随时打开。返回键 = 不换 */
public class LanguageActivity extends Activity {
    private static final int BLUE = Color.parseColor("#1A73E8"), INK = Color.parseColor("#0F1D33"), CARD = Color.parseColor("#F2F5FA");

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        TextView ko = card(row, "한국어", true), zh = card(row, "中文", false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        page.setBackgroundColor(Color.WHITE);
        row.setClipChildren(false); // 选中的卡片会放大一点，别被裁掉边
        page.setClipChildren(false);
        page.addView(row);
        // 圣诞季多一个开关：桌面的飘雪、彩灯和音乐
        if (Theme.christmas()) festive(page);
        setContentView(page);
        (Lang.korean() ? ko : zh).requestFocus();
    }

    private TextView card(LinearLayout row, String text, boolean ko) {
        int w = getResources().getDisplayMetrics().widthPixels;
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, w * 0.05f);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        int[][] st = {{android.R.attr.state_focused}, {}};
        t.setTextColor(new ColorStateList(st, new int[]{Color.WHITE, INK}));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(st[0], round(BLUE, w));
        bg.addState(st[1], round(CARD, w));
        t.setBackground(bg);
        t.setOnFocusChangeListener((v, on) -> v.animate().scaleX(on ? 1.06f : 1).scaleY(on ? 1.06f : 1).setDuration(120));
        t.setOnClickListener(v -> pick(ko));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (w * 0.3f), (int) (w * 0.2f));
        lp.setMargins((int) (w * 0.025f), 0, (int) (w * 0.025f), 0);
        row.addView(t, lp);
        return t;
    }

    private void festive(LinearLayout page) {
        int w = getResources().getDisplayMetrics().widthPixels;
        TextView t = new TextView(this);
        Runnable label = () -> {
            boolean on = Festive.enabled(this);
            t.setText(Lang.korean() ? "크리스마스 장식 " + (on ? "켜짐" : "꺼짐") : "圣诞装饰 " + (on ? "开" : "关"));
        };
        label.run();
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, w * 0.018f);
        t.setGravity(Gravity.CENTER);
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        int[][] st = {{android.R.attr.state_focused}, {}};
        t.setTextColor(new ColorStateList(st, new int[]{Color.WHITE, INK}));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(st[0], round(Color.parseColor("#C8323C"), w));
        bg.addState(st[1], round(CARD, w));
        t.setBackground(bg);
        t.setPadding((int) (w * 0.025f), (int) (w * 0.01f), (int) (w * 0.025f), (int) (w * 0.01f));
        t.setOnClickListener(v -> { Festive.enable(this, !Festive.enabled(this)); label.run(); });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.topMargin = (int) (w * 0.04f);
        page.addView(t, lp);
    }

    private static GradientDrawable round(int color, int w) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(w * 0.02f);
        return g;
    }

    private void pick(boolean ko) {
        if (!Lang.apply(this, ko)) Toast.makeText(getApplicationContext(), "언어를 바꿀 권한이 없어요 · 没有切换语言的权限", Toast.LENGTH_LONG).show();
        Lang.goHome(this);
        finish();
    }
}
