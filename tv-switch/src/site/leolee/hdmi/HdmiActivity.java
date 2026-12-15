package site.leolee.hdmi;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.os.Bundle;

/**
 * 桌面上的「Switch」入口：直接切到接着游戏机的 HDMI。
 * 这台峰米的 HDMI 是联发科私有实现，第三方桌面的标准信号源接口打不开，
 * 只能带上 passthrough 地址去调峰米自己的输入页 com.formovie.tvinput。
 */
public class HdmiActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        String id = pick();
        Intent it = new Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(id));
        it.setComponent(new ComponentName("com.formovie.tvinput", "com.formovie.tvinput.MainActivity"));
        it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try { startActivity(it); } catch (Exception e) { it.setComponent(null); try { startActivity(it); } catch (Exception ignored) { } }
        finish();
    }

    /** 优先挑插着线的 HDMI 口，都没插就用 Switch 平时那个口 */
    private String pick() {
        String fallback = "com.mediatek.tvinput/.hdmi.HDMIInputService/HW5";
        try {
            TvInputManager tm = (TvInputManager) getSystemService(Context.TV_INPUT_SERVICE);
            for (TvInputInfo i : tm.getTvInputList()) {
                if (i.getType() != TvInputInfo.TYPE_HDMI || i.getParentId() != null) continue;
                if (tm.getInputState(i.getId()) == TvInputManager.INPUT_STATE_CONNECTED) return i.getId();
            }
        } catch (Exception ignored) { }
        return fallback;
    }
}
