package cc.mcstory.lmcore.api;

public final class ProxyTransferResult {
    private final boolean success;
    private final String code;
    private final String message;

    private ProxyTransferResult(boolean success, String code, String message) {
        this.success = success;
        this.code = normalize(code, success ? "OK" : "UNKNOWN");
        this.message = normalize(message, this.code);
    }

    public static ProxyTransferResult success(String code, String message) {
        return new ProxyTransferResult(true, code, message);
    }

    public static ProxyTransferResult failure(String code, String message) {
        return new ProxyTransferResult(false, code, message);
    }

    public boolean isSuccess() {
        return success;
    }

    public String getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    private static String normalize(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }
}
