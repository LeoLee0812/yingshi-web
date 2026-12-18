package site.leolee.home;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;

/** 现在的网络、梯子、蓝牙音箱是什么状态 */
final class Net {
    static final class State {
        boolean wifi, wired, vpn;
        String ssid, speaker;
        int mhz;
    }

    private Net() { }

    static State state(Context c) {
        State s = new State();
        try {
            ConnectivityManager cm = (ConnectivityManager) c.getSystemService(Context.CONNECTIVITY_SERVICE);
            for (Network n : cm.getAllNetworks()) {
                NetworkCapabilities k = cm.getNetworkCapabilities(n);
                if (k == null) continue;
                if (k.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) s.vpn = true;
                else if (k.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) s.wifi = true;
                else if (k.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) s.wired = true;
            }
            if (s.wifi) {
                WifiInfo i = ((WifiManager) c.getApplicationContext().getSystemService(Context.WIFI_SERVICE)).getConnectionInfo();
                String id = i == null || i.getSSID() == null ? "" : i.getSSID().replace("\"", "");
                if (!id.isEmpty() && !id.startsWith("<unknown")) s.ssid = id;
                if (i != null) s.mhz = i.getFrequency();
            }
            BluetoothAdapter b = BluetoothAdapter.getDefaultAdapter();
            if (b != null && b.isEnabled() && b.getProfileConnectionState(BluetoothProfile.A2DP) == BluetoothProfile.STATE_CONNECTED) {
                s.speaker = Lang.t("蓝牙音箱", "블루투스 스피커");
                for (BluetoothDevice d : b.getBondedDevices()) if (d.getBluetoothClass() != null && d.getBluetoothClass().getMajorDeviceClass() == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO && d.getName() != null) s.speaker = d.getName().replaceAll("-(App|Audio|BLE)$", "");
            }
        } catch (RuntimeException ignored) { }
        return s;
    }
}
