package com.cryptoexchange.auth.logging;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.pattern.CompositeConverter;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Logback composite converter masking sensitive authentication credentials and cryptographic tokens
 * in application logs to defend against credential exfiltration.
 */
public class MaskingPatternConverter extends CompositeConverter<ILoggingEvent> {

    private static final String MASK = "[PROTECTED]";

    private static final Pattern SENSITIVE_KV_PATTERN =
            Pattern.compile(
                    "(?i)(\"(?:password|passwd|pwd|accessToken|refreshToken|tempToken|tokenHash|rawRefreshToken|secret|totp|totpCode|secretEncrypted|backupCode|backupCodes|qrCodeUri)\"\\s*[:=]\\s*\")([^\"]+)(\")|"
                            + "(\"(?:backupCodes)\"\\s*[:=]\\s*\\[)([^\\]]*)(\\])|"
                            + "((?:password|passwd|pwd|accessToken|refreshToken|tempToken|tokenHash|rawRefreshToken|secret|totp|totpCode|secretEncrypted|backupCode|backupCodes|qrCodeUri)\\s*[=:]\\s*)([^,\\s}\\]&]+)");

    private static final Pattern BEARER_PATTERN =
            Pattern.compile(
                    "(Bearer\\s+)[A-Za-z0-9\\-_=]+\\.[A-Za-z0-9\\-_=]+\\.?[A-Za-z0-9\\-_=]*");

    @Override
    protected String transform(ILoggingEvent event, String in) {
        if (in == null || in.isEmpty()) {
            return in;
        }
        return maskSensitiveData(in);
    }

    /**
     * Masks sensitive tokens, passwords, and secrets in the provided message string.
     *
     * @param message raw log message
     * @return sanitized log message with sensitive values replaced by [PROTECTED]
     */
    public static String maskSensitiveData(String message) {
        if (message == null || message.isEmpty()) {
            return message;
        }

        String masked = BEARER_PATTERN.matcher(message).replaceAll("$1" + MASK);

        Matcher matcher = SENSITIVE_KV_PATTERN.matcher(masked);
        StringBuilder sb = new StringBuilder();
        while (matcher.find()) {
            if (matcher.group(1) != null) {
                matcher.appendReplacement(
                        sb, Matcher.quoteReplacement(matcher.group(1) + MASK + matcher.group(3)));
            } else if (matcher.group(4) != null) {
                matcher.appendReplacement(
                        sb, Matcher.quoteReplacement(matcher.group(4) + MASK + matcher.group(6)));
            } else if (matcher.group(7) != null) {
                matcher.appendReplacement(sb, Matcher.quoteReplacement(matcher.group(7) + MASK));
            }
        }
        matcher.appendTail(sb);
        return sb.toString();
    }
}
