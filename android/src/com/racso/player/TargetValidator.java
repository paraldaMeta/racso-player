package com.racso.player;

import android.net.Uri;

import java.util.Locale;
import java.util.regex.Pattern;

/**
 * URL, filename, MIME, and WebView navigation validation helpers
 * mirroring Racso Player macOS security boundaries.
 */
final class TargetValidator {

    static final String VIRTUAL_SCHEME = "https";
    static final String VIRTUAL_HOST = "racso.local";
    static final String VIRTUAL_ORIGIN = VIRTUAL_SCHEME + "://" + VIRTUAL_HOST;

    private static final Pattern HAS_SCHEME = Pattern.compile("^[a-zA-Z][a-zA-Z0-9+.-]*:.*");
    private static final Pattern SHORTHAND_DOMAIN =
            Pattern.compile("^[a-zA-Z0-9.-]+\\.[a-zA-Z]{2,}(:\\d+)?(/|$|\\?|#).*");
    private static final Pattern CONTROL_OR_SPACE = Pattern.compile("[\\u0000-\\u001F\\u007F\\s]");

    static boolean mayServe(boolean local,int view,int active){return local && view==active;}

    private TargetValidator() {
    }

    static final class UrlResult {
        final boolean ok;
        final String url;
        final String title;
        final String subtitle;
        final String error;

        private UrlResult(boolean ok, String url, String title, String subtitle, String error) {
            this.ok = ok;
            this.url = url;
            this.title = title;
            this.subtitle = subtitle;
            this.error = error;
        }

        static UrlResult ok(String url, String title, String subtitle) {
            return new UrlResult(true, url, title, subtitle, null);
        }

        static UrlResult fail(String error) {
            return new UrlResult(false, null, null, null, error);
        }
    }

    static UrlResult validateWebUrl(String rawInput) {
        if (rawInput == null) {
            return UrlResult.fail("请输入有效的网址。");
        }
        String trimmed = rawInput.trim();
        if (trimmed.isEmpty()) {
            return UrlResult.fail("请输入 https:// 或 http:// 网址。");
        }
        if (CONTROL_OR_SPACE.matcher(trimmed).find()) {
            return UrlResult.fail("网址格式包含无效字符或空格。");
        }

        String candidate = trimmed;
        if (!candidate.contains("://")) {
            if (SHORTHAND_DOMAIN.matcher(candidate).matches()) {
                candidate = "https://" + candidate;
            } else {
                return UrlResult.fail("仅支持 https:// 或 http:// 开头的网址。");
            }
        }

        Uri parsed;
        try {
            parsed = Uri.parse(candidate);
        } catch (Exception e) {
            return UrlResult.fail("网址格式无效，请检查后重试。");
        }

        String scheme = parsed.getScheme() == null ? "" : parsed.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) {
            return UrlResult.fail("出于安全限制，已拒绝不安全的协议 (" + scheme + ":)，仅支持 https:// 或 http://。");
        }

        String host = parsed.getHost();
        if (host == null || host.trim().isEmpty()) {
            return UrlResult.fail("网址缺少有效的主机名。");
        }
        if (parsed.getUserInfo()!=null || parsed.getPort()>65535 || VIRTUAL_HOST.equalsIgnoreCase(host)) {
            return UrlResult.fail("保留域名不可作为外部网址打开。");
        }

        String normalized = normalizeWebUri(parsed, scheme, host);
        String title = parsed.getPort() > 0 ? (host.toLowerCase(Locale.ROOT) + ":" + parsed.getPort())
                : host.toLowerCase(Locale.ROOT);
        return UrlResult.ok(normalized, title, normalized);
    }

    private static String normalizeWebUri(Uri parsed, String scheme, String host) {
        StringBuilder sb = new StringBuilder();
        sb.append(scheme).append("://").append(host.toLowerCase(Locale.ROOT));
        int port = parsed.getPort();
        if (port > 0 && !((port == 80 && "http".equals(scheme)) || (port == 443 && "https".equals(scheme)))) {
            sb.append(':').append(port);
        }
        String encodedPath = parsed.getEncodedPath();
        if (encodedPath == null || encodedPath.isEmpty()) {
            sb.append('/');
        } else {
            sb.append(encodedPath);
        }
        String encodedQuery = parsed.getEncodedQuery();
        if (encodedQuery != null) {
            sb.append('?').append(encodedQuery);
        }
        String encodedFragment = parsed.getEncodedFragment();
        if (encodedFragment != null) {
            sb.append('#').append(encodedFragment);
        }
        return sb.toString();
    }

    static boolean isHtmlFileName(String name) {
        if (name == null) {
            return false;
        }
        String lower = name.trim().toLowerCase(Locale.ROOT);
        return lower.endsWith(".html") || lower.endsWith(".htm");
    }

    static boolean isHtmlMime(String mime) {
        if (mime == null) {
            return false;
        }
        String lower = mime.trim().toLowerCase(Locale.ROOT);
        return "text/html".equals(lower) || "application/xhtml+xml".equals(lower);
    }

    static boolean isVirtualHostUri(Uri uri) {
        if (uri == null) {
            return false;
        }
        return VIRTUAL_SCHEME.equalsIgnoreCase(uri.getScheme())
                && VIRTUAL_HOST.equalsIgnoreCase(uri.getHost()) && uri.getUserInfo()==null && (uri.getPort()==-1 || uri.getPort()==443);
    }

    static boolean isAllowedTopLevelNavigation(Uri uri, boolean localMode) {
        if (uri == null || uri.getScheme() == null) {
            return false;
        }
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if ("https".equals(scheme) || "http".equals(scheme)) {
            if (VIRTUAL_HOST.equalsIgnoreCase(uri.getHost())) {
                return localMode && isVirtualHostUri(uri);
            }
            return true;
        }
        return false;
    }

    static String stripQueryAndFragment(String url) {
        if (url == null) {
            return "";
        }
        int q = url.indexOf('?');
        int h = url.indexOf('#');
        int cut = url.length();
        if (q >= 0 && q < cut) {
            cut = q;
        }
        if (h >= 0 && h < cut) {
            cut = h;
        }
        return url.substring(0, cut);
    }
}
