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
    private static final int INK = 0xFF1C1A20, CARD = 0x1FFFFFFF;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER);
        TextView ko = card(row, "한국어", true), zh = card(row, "中文", false);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setGravity(Gravity.CENTER);
        // 跟桌面一套的深色，开机时不刺眼
        page.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[] {0xFF232A3D, 0xFF12141C, 0xFF1D1726}));
        row.setClipChildren(false); // 选中的卡片会放大一点，别被裁掉边
        page.setClipChildren(false);
        page.addView(row);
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
        t.setTextColor(new ColorStateList(st, new int[]{INK, Color.WHITE}));
        StateListDrawable bg = new StateListDrawable();
        bg.addState(st[0], round(Color.WHITE, w));
        bg.addState(st[1], round(CARD, w));
        t.setBackground(bg);
        t.setOnFocusChangeListener((v, on) -> v.animate().scaleX(on ? 1.06f : 1).scaleY(on ? 1.06f : 1).setDuration(120));
        t.setOnClickListener(v -> pick(ko));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams((int) (w * 0.3f), (int) (w * 0.2f));
        lp.setMargins((int) (w * 0.025f), 0, (int) (w * 0.025f), 0);
        row.addView(t, lp);
        return t;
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
