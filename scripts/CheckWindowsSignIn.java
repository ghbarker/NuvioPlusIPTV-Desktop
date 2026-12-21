/*
 * Copyright (C) 2026 ghbarker
 * Originally developed for Nuvio + IPTV
 * https://github.com/ghbarker/NuvioPlusIPTV-Desktop
 *
 * SPDX-License-Identifier: GPL-3.0-only
 */
import com.nuvio.app.core.network.ServerConfigurationKt;
import java.net.URI;

/** Check the packaged app's official client without opening a user profile or contacting the server. */
class CheckWindowsSignIn {
    public static void main(String[] args) {
        var config = ServerConfigurationKt.officialConfiguration();
        var address = URI.create(config.getBackendUrl());
        if (!"https".equalsIgnoreCase(address.getScheme()) || address.getHost() == null
                || config.getPublishableKey().isBlank()) {
            throw new IllegalStateException("Windows sign-in configuration is missing or invalid");
        }
        System.out.println("Windows sign-in configuration is present in the packaged app.");
    }
}
