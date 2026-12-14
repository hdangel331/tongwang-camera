package cn.tongwang.cam;

import android.content.Context;
import android.net.*;
import java.net.*;

final class WifiLan {
    final Inet4Address ip;
    final int prefix;
    final Network network;
    private WifiLan(Inet4Address address, int bits, Network net) {
        ip=address; prefix=bits; network=net;
    }

    boolean matches(WifiLan other) {
        return other!=null && network.equals(other.network) && ip.equals(other.ip) && prefix==other.prefix;
    }

    @SuppressWarnings("deprecation")
    static WifiLan current(Context context) {
        ConnectivityManager manager = (ConnectivityManager)context.getSystemService(Context.CONNECTIVITY_SERVICE);
        if (manager == null) return null;
        try {
            for (Network net : manager.getAllNetworks()) {
                NetworkCapabilities cap = manager.getNetworkCapabilities(net);
                if (cap==null || !cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                        || !cap.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
                LinkProperties lp = manager.getLinkProperties(net);
                if (lp==null) continue;
                for (LinkAddress entry : lp.getLinkAddresses()) {
                    InetAddress ip = entry.getAddress();
                    if (ip instanceof Inet4Address && ip.isSiteLocalAddress() && entry.getPrefixLength()>0)
                        return new WifiLan((Inet4Address)ip,entry.getPrefixLength(),net);
                }
            }
        } catch (RuntimeException ignored) {}
        return null;
    }
}
