// SPDX-License-Identifier: GPL-3.0-or-later

package io.github.gitucc.edgenewbing;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class EdgePatchPolicyTest {

    @Test
    public void isMainEdgeProcessMatchesOnlyMainProcesses() {
        assertTrue(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx"));
        assertTrue(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx.beta"));
        assertTrue(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx.dev"));
        assertTrue(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx.canary"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx:sandboxed_process0"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx:privileged_process0"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx.beta:sandboxed_process0"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx.canary:privileged_process0"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess("com.microsoft.emmx.unknown"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess("com.example.other"));
        assertFalse(EdgePatchPolicy.isMainEdgeProcess(null));
    }

    @Test
    public void normalizeCountryCodeReplacesOnlyChina() {
        assertEquals("US", EdgePatchPolicy.normalizeCountryCode("CN"));
        assertEquals("US", EdgePatchPolicy.normalizeCountryCode("cn"));
        assertEquals("US", EdgePatchPolicy.normalizeCountryCode(" CN "));
        assertEquals("TW", EdgePatchPolicy.normalizeCountryCode("TW"));
        assertEquals("US", EdgePatchPolicy.normalizeCountryCode("US"));
        assertEquals("", EdgePatchPolicy.normalizeCountryCode(""));
        assertNull(EdgePatchPolicy.normalizeCountryCode(null));
    }

    @Test
    public void shouldForceTruePreferenceMatchesOnlyCopilotRegionKey() {
        assertTrue(EdgePatchPolicy.shouldForceTruePreference("Edge.Codex.RegionPassed"));
        assertFalse(EdgePatchPolicy.shouldForceTruePreference("edge.codex.regionpassed"));
        assertFalse(EdgePatchPolicy.shouldForceTruePreference("search_region"));
        assertFalse(EdgePatchPolicy.shouldForceTruePreference(null));
    }

    @Test
    public void isWwwBingHttpUrlMatchesOnlyValidHostBoundaries() {
        assertTrue(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com"));
        assertTrue(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com/"));
        assertTrue(EdgePatchPolicy.isWwwBingHttpUrl("http://WWW.BING.COM/search?q=test"));
        assertTrue(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com:443/robots.txt"));
        assertTrue(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com:443"));
        assertTrue(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com:443?q=1"));

        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com.evil.com/"));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com:pass@evil.com/"));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com:8080@evil.com/"));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl("https://www.bing.com:abc/"));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl("https://cn.bing.com/"));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl("javascript:alert(1)"));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl(null));
        assertFalse(EdgePatchPolicy.isWwwBingHttpUrl(""));
    }

    @Test
    public void rewriteCnBingToWwwReplacesOnlyHostSpan() {
        assertEquals(
                "https://www.bing.com/",
                EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com/")
        );
        assertEquals(
                "https://www.bing.com",
                EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com")
        );
        assertEquals(
                "https://www.bing.com/search?q=cn.bing.com&PC=EMMX01#top",
                EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com/search?q=cn.bing.com&PC=EMMX01#top")
        );
        assertEquals(
                "http://www.bing.com:443/robots.txt",
                EdgePatchPolicy.rewriteCnBingToWww("http://CN.BING.COM:443/robots.txt")
        );
        assertEquals(
                "https://www.bing.com:443",
                EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com:443")
        );

        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com.evil.com/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com@evil.com/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com:pass@evil.com/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com:8080@evil.com/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://cn.bing.com:abc/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://www.bing.com/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww("https://example.com/?u=https://cn.bing.com/"));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww(null));
        assertNull(EdgePatchPolicy.rewriteCnBingToWww(""));
    }
}
