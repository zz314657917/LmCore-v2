package cc.mcstory.lmcore.waterfallbridge;

import java.lang.reflect.Method;

final class ProxyRuntimeIdentity {
    private final String proxyName;
    private final String proxyVersion;
    private final String implementationTitle;
    private final String implementationVersion;
    private final String proxyClassName;

    private ProxyRuntimeIdentity(String proxyName, String proxyVersion, String implementationTitle,
                                 String implementationVersion, String proxyClassName) {
        this.proxyName = defaultIfBlank(proxyName, "unknown");
        this.proxyVersion = defaultIfBlank(proxyVersion, "unknown");
        this.implementationTitle = trimToEmpty(implementationTitle);
        this.implementationVersion = trimToEmpty(implementationVersion);
        this.proxyClassName = defaultIfBlank(proxyClassName, "unknown");
    }

    static ProxyRuntimeIdentity detect(Object proxy) {
        if (proxy == null) {
            return new ProxyRuntimeIdentity("unknown", "unknown", "", "", "unknown");
        }
        Class<?> proxyClass = proxy.getClass();
        Package runtimePackage = proxyClass.getPackage();
        Package apiPackage = net.md_5.bungee.api.ProxyServer.class.getPackage();
        return new ProxyRuntimeIdentity(
                invokeString(proxy, "getName"),
                invokeString(proxy, "getVersion"),
                firstNonBlank(packageTitle(runtimePackage), packageTitle(apiPackage)),
                firstNonBlank(packageVersion(runtimePackage), packageVersion(apiPackage)),
                proxyClass.getName()
        );
    }

    static ProxyRuntimeIdentity of(String proxyName, String proxyVersion, String implementationTitle,
                                   String implementationVersion, String proxyClassName) {
        return new ProxyRuntimeIdentity(proxyName, proxyVersion, implementationTitle, implementationVersion, proxyClassName);
    }

    String toLogLine() {
        StringBuilder builder = new StringBuilder();
        builder.append("proxy=").append(proxyName)
                .append(", version=").append(proxyVersion);
        appendImplementation(builder);
        builder.append(", class=").append(proxyClassName);
        return builder.toString();
    }

    String toDiagnosticLine() {
        return toLogLine();
    }

    private void appendImplementation(StringBuilder builder) {
        if (!implementationTitle.isEmpty() || !implementationVersion.isEmpty()) {
            builder.append(", implementation=");
            if (!implementationTitle.isEmpty()) {
                builder.append(implementationTitle);
            }
            if (!implementationTitle.isEmpty() && !implementationVersion.isEmpty()) {
                builder.append(" ");
            }
            if (!implementationVersion.isEmpty()) {
                builder.append(implementationVersion);
            }
        }
    }

    private static String invokeString(Object target, String methodName) {
        try {
            Method method = target.getClass().getMethod(methodName);
            Object value = method.invoke(target);
            return value == null ? "" : String.valueOf(value);
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String packageTitle(Package source) {
        return source == null ? "" : trimToEmpty(source.getImplementationTitle());
    }

    private static String packageVersion(Package source) {
        return source == null ? "" : trimToEmpty(source.getImplementationVersion());
    }

    private static String firstNonBlank(String first, String second) {
        String normalized = trimToEmpty(first);
        return normalized.isEmpty() ? trimToEmpty(second) : normalized;
    }

    private static String defaultIfBlank(String value, String fallback) {
        String normalized = trimToEmpty(value);
        return normalized.isEmpty() ? fallback : normalized;
    }

    private static String trimToEmpty(String value) {
        return value == null ? "" : value.trim();
    }
}
