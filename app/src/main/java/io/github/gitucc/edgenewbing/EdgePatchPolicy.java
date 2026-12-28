// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.gitucc.edgenewbing;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

final class EdgePatchPolicy {

    static final Set<String> SUPPORTED_PACKAGES = Collections.unmodifiableSet(
            new HashSet<>(Arrays.asList(
                    "com.microsoft.emmx",
                    "com.microsoft.emmx.beta",
                    "com.microsoft.emmx.dev",
                    "com.microsoft.emmx.canary"
            ))
    );
    static final String CHROME_SPLIT_NAME = "chrome";
    static final String BING_WWW_HOST = "www.bing.com";
    static final String BING_CN_HOST = "cn.bing.com";
    static final String BING_BASE_URL_SWITCH = "bing-base-url";
    static final String BING_INTERNATIONAL_BASE_URL = "https://www.bing.com/";
    static final String NON_CN_COUNTRY_CODE = "US";
    static final String COPILOT_REGION_PASSED_KEY = "Edge.Codex.RegionPassed";

    private static final String SCHEME_HTTPS = "https://";
    private static final String SCHEME_HTTP = "http://";

    private EdgePatchPolicy() {
    }

    static boolean isMainEdgeProcess(String processName) {
        return processName != null && SUPPORTED_PACKAGES.contains(processName);
    }

    static String normalizeCountryCode(String countryCode) {
        if (countryCode != null && "CN".equalsIgnoreCase(countryCode.trim())) {
            return NON_CN_COUNTRY_CODE;
        }
        return countryCode;
    }

    static boolean shouldForceTruePreference(Object key) {
        return COPILOT_REGION_PASSED_KEY.equals(key);
    }

    static boolean isWwwBingHttpUrl(String url) {
        return matchHttpHostStart(url, BING_WWW_HOST) >= 0;
    }

    static String rewriteCnBingToWww(String url) {
        int hostStart = matchHttpHostStart(url, BING_CN_HOST);
        if (hostStart < 0) {
            return null;
        }
        return url.substring(0, hostStart)
                + BING_WWW_HOST
                + url.substring(hostStart + BING_CN_HOST.length());
    }

    private static int matchHttpHostStart(String url, String host) {
        if (url == null) {
            return -1;
        }
        int hostStart;
        if (url.regionMatches(true, 0, SCHEME_HTTPS, 0, SCHEME_HTTPS.length())) {
            hostStart = SCHEME_HTTPS.length();
        } else if (url.regionMatches(true, 0, SCHEME_HTTP, 0, SCHEME_HTTP.length())) {
            hostStart = SCHEME_HTTP.length();
        } else {
            return -1;
        }
        if (!url.regionMatches(true, hostStart, host, 0, host.length())) {
            return -1;
        }
        int boundary = hostStart + host.length();
        if (boundary == url.length()) {
            return hostStart;
        }
        char next = url.charAt(boundary);
        if (next == '/' || next == '?' || next == '#') {
            return hostStart;
        }
        if (next == ':') {
            int portEnd = boundary + 1;
            while (portEnd < url.length()) {
                char c = url.charAt(portEnd);
                if (c < '0' || c > '9') {
                    break;
                }
                portEnd++;
            }
            if (portEnd == url.length()) {
                return hostStart;
            }
            char afterPort = url.charAt(portEnd);
            if (afterPort == '/' || afterPort == '?' || afterPort == '#') {
                return hostStart;
            }
        }
        return -1;
    }
}
