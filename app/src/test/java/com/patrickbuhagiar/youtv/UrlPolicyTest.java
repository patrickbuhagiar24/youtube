package com.patrickbuhagiar.youtv;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class UrlPolicyTest {
    @Test
    public void inAppHostsIncludeYouTubeAndGoogleAuth() {
        assertTrue(UrlPolicy.isInAppHost("youtube.com"));
        assertTrue(UrlPolicy.isInAppHost("www.youtube.com"));
        assertTrue(UrlPolicy.isInAppHost("m.youtube.com"));
        assertTrue(UrlPolicy.isInAppHost("www.youtube-nocookie.com"));
        assertTrue(UrlPolicy.isInAppHost("accounts.google.com"));
        assertTrue(UrlPolicy.isInAppHost("consent.google.com"));
        assertFalse(UrlPolicy.isInAppHost("notyoutube.com"));
        assertFalse(UrlPolicy.isInAppHost("example.com"));
    }

    @Test
    public void classifyNavigationHandlesTargetsAndSchemes() {
        assertEquals(
                UrlPolicy.Action.ALLOW,
                UrlPolicy.classifyNavigation("https://www.youtube.com/watch?v=abc", false)
        );
        assertEquals(
                UrlPolicy.Action.LOAD_IN_CURRENT_SESSION,
                UrlPolicy.classifyNavigation("https://www.youtube.com/watch?v=abc", true)
        );
        assertEquals(
                UrlPolicy.Action.LOAD_IN_CURRENT_SESSION,
                UrlPolicy.classifyNavigation("https://accounts.google.com/ServiceLogin", true)
        );
        assertEquals(
                UrlPolicy.Action.OPEN_EXTERNAL,
                UrlPolicy.classifyNavigation("https://example.org/info", true)
        );
        assertEquals(
                UrlPolicy.Action.ALLOW,
                UrlPolicy.classifyNavigation("about:blank", false)
        );
        assertEquals(
                UrlPolicy.Action.DENY,
                UrlPolicy.classifyNavigation("about:blank", true)
        );
        assertEquals(
                UrlPolicy.Action.DENY,
                UrlPolicy.classifyNavigation("intent://scan/#Intent;scheme=zxing;end", false)
        );
        assertEquals(
                UrlPolicy.Action.DENY,
                UrlPolicy.classifyNavigation("javascript:alert(1)", false)
        );
    }

    @Test
    public void safeExternalUriRequiresHttpOrHttpsWithHost() {
        assertTrue(UrlPolicy.isSafeExternalUri("https://example.org/page"));
        assertTrue(UrlPolicy.isSafeExternalUri("http://example.org/page"));
        assertFalse(UrlPolicy.isSafeExternalUri("file:///etc/passwd"));
        assertFalse(UrlPolicy.isSafeExternalUri("https://"));
        assertFalse(UrlPolicy.isSafeExternalUri(""));
    }
}
