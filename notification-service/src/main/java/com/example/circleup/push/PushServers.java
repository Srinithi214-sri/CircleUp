package com.example.circleup.push;

import java.net.URI;
import java.util.List;

//The push servers browsers use. The address we send to comes from the user, so without this list
//anyone could make this service call any address they like, including ones inside our own network.
final class PushServers {

    private static final List<String> HOSTS = List.of(
            "fcm.googleapis.com",           //Chrome, Edge on Android, Brave, Opera, Samsung Internet
            "push.services.mozilla.com",    //Firefox
            "push.apple.com",               //Safari
            "notify.windows.com");          //Edge on Windows

    private PushServers() {
    }

    static boolean isKnown(String endpoint) {
        try {
            URI uri = URI.create(endpoint);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && host != null && uri.getPort() == -1 && uri.getUserInfo() == null
                    && HOSTS.stream().anyMatch(known -> host.equals(known) || host.endsWith("." + known));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
