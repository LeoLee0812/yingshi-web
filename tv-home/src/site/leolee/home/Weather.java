package site.leolee.home;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;
import org.json.JSONObject;

/** 天气：城市写在设置里（不按网络猜，开着梯子会猜到国外去），半小时问一次 open-meteo，不用钥匙 */
final class Weather {
    private Weather() { }

    /** 后台线程叫。返回有没有变 */
    static boolean refresh(Context c) {
        SharedPreferences sp = Store.sp(c);
        String lat = sp.getString("lat", ""), lon = sp.getString("lon", "");
        long now = System.currentTimeMillis(), at = sp.getLong("wxAt", 0);
        if (lat.isEmpty() || lon.isEmpty() || now - at < 30 * 60000L && now >= at) return false;
        try {
            JSONObject j = new JSONObject(Http.text("https://api.open-meteo.com/v1/forecast?latitude=" + lat + "&longitude=" + lon + "&current=temperature_2m,weather_code,is_day&timezone=auto", null)).getJSONObject("current");
            sp.edit().putLong("wxAt", now).putInt("wxC", (int) Math.round(j.getDouble("temperature_2m"))).putInt("wx", j.getInt("weather_code")).putBoolean("wxDay", j.optInt("is_day", 1) == 1).apply();
            return true;
        } catch (Exception e) { Log.w(UI.TAG, "天气这次没问到：" + e); return false; }
    }

    /** 没问到过，或者半天没更新了，就不显示 */
    static boolean known(Context c) { return System.currentTimeMillis() - Store.sp(c).getLong("wxAt", 0) < 12 * 3600000L; }

    static int icon(Context c) {
        int w = Store.sp(c).getInt("wx", 0);
        boolean day = Store.sp(c).getBoolean("wxDay", true);
        return w == 0 ? (day ? R.drawable.ic_sun : R.drawable.ic_moon) : w <= 2 ? (day ? R.drawable.ic_cloud_sun : R.drawable.ic_cloud_moon) : w == 3 ? R.drawable.ic_cloud
                : w <= 48 ? R.drawable.ic_cloud_fog : w >= 95 ? R.drawable.ic_cloud_lightning : w >= 71 && w <= 77 || w == 85 || w == 86 ? R.drawable.ic_cloud_snow : R.drawable.ic_cloud_rain;
    }

    static String text(Context c) {
        SharedPreferences sp = Store.sp(c);
        return sp.getInt("wxC", 0) + "°";
    }
}
