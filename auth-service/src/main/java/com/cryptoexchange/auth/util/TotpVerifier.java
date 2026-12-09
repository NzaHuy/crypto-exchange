package com.cryptoexchange.auth.util;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Locale;
import java.util.OptionalLong;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Pure Java 21 RFC 6238 TOTP verifier using HMAC-SHA1, 6-digit codes, 30-second time steps, and
 * constant-time comparison with +/- 1 step drift tolerance.
 */
public final class TotpVerifier {

    public static final int CODE_DIGITS = 6;
    public static final long PERIOD_SECONDS = 30L;
    public static final int TIME_DRIFT_STEPS = 1;
    private static final String HMAC_ALGORITHM = "HmacSHA1";
    private static final int MODULUS = 1_000_000;

    private TotpVerifier() {
        // Prevent instantiation of utility class
    }

    /**
     * Verifies a 6-digit TOTP code against a Base32-encoded secret at the current UTC instant.
     *
     * @param base32Secret Base32-encoded shared secret
     * @param code submitted 6-digit TOTP code
     * @return true if the code matches within the +/- 1 step window
     */
    public static boolean verify(String base32Secret, String code) {
        return verify(base32Secret, code, Instant.now());
    }

    /**
     * Verifies a 6-digit TOTP code against a Base32-encoded secret at a specific instant.
     *
     * @param base32Secret Base32-encoded shared secret
     * @param code submitted 6-digit TOTP code
     * @param now evaluation instant
     * @return true if the code matches within the +/- 1 step window
     */
    public static boolean verify(String base32Secret, String code, Instant now) {
        return verifyAndGetStep(base32Secret, code, now).isPresent();
    }

    /**
     * Verifies a 6-digit TOTP code against a Base32-encoded secret at a specific instant and
     * returns the matched 30-second time step.
     *
     * @param base32Secret Base32-encoded shared secret
     * @param code submitted 6-digit TOTP code
     * @param now evaluation instant
     * @return matched time step if valid within +/- 1 step window, empty otherwise
     */
    public static OptionalLong verifyAndGetStep(String base32Secret, String code, Instant now) {
        if (base32Secret == null || base32Secret.isBlank()) {
            throw new IllegalArgumentException("Base32 secret must not be blank");
        }
        if (now == null) {
            throw new IllegalArgumentException("Evaluation instant must not be null");
        }
        if (code == null || !isSixDigits(code)) {
            return OptionalLong.empty();
        }

        byte[] secretBytes = Base32Utils.decode(base32Secret);
        if (secretBytes.length == 0) {
            throw new IllegalArgumentException("Decoded Base32 secret must not be empty");
        }

        long currentStep = Math.floorDiv(now.getEpochSecond(), PERIOD_SECONDS);
        byte[] submittedBytes = code.getBytes(StandardCharsets.US_ASCII);

        OptionalLong matchedStep = OptionalLong.empty();
        for (int offset = -TIME_DRIFT_STEPS; offset <= TIME_DRIFT_STEPS; offset++) {
            long candidateStep = currentStep + offset;
            String candidate = generateCode(secretBytes, candidateStep);
            byte[] candidateBytes = candidate.getBytes(StandardCharsets.US_ASCII);
            if (MessageDigest.isEqual(submittedBytes, candidateBytes)) {
                matchedStep = OptionalLong.of(candidateStep);
            }
        }
        return matchedStep;
    }

    /**
     * Generates a 6-digit RFC 6238 TOTP code for a Base32 secret at the given instant.
     *
     * @param base32Secret Base32-encoded shared secret
     * @param now evaluation instant
     * @return zero-padded 6-digit TOTP code
     */
    public static String generateCode(String base32Secret, Instant now) {
        if (base32Secret == null || base32Secret.isBlank()) {
            throw new IllegalArgumentException("Base32 secret must not be blank");
        }
        if (now == null) {
            throw new IllegalArgumentException("Evaluation instant must not be null");
        }
        byte[] secretBytes = Base32Utils.decode(base32Secret);
        long step = Math.floorDiv(now.getEpochSecond(), PERIOD_SECONDS);
        return generateCode(secretBytes, step);
    }

    private static String generateCode(byte[] secretBytes, long timeStep) {
        try {
            byte[] counterBytes = ByteBuffer.allocate(Long.BYTES).putLong(timeStep).array();
            Mac mac = Mac.getInstance(HMAC_ALGORITHM);
            mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
            byte[] hash = mac.doFinal(counterBytes);

            int offset = hash[hash.length - 1] & 0x0F;
            int binary =
                    ((hash[offset] & 0x7F) << 24)
                            | ((hash[offset + 1] & 0xFF) << 16)
                            | ((hash[offset + 2] & 0xFF) << 8)
                            | (hash[offset + 3] & 0xFF);
            int otp = binary % MODULUS;
            return String.format(Locale.ROOT, "%06d", otp);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("Failed to compute TOTP HMAC-SHA1 code", e);
        }
    }

    private static boolean isSixDigits(String code) {
        if (code.length() != CODE_DIGITS) {
            return false;
        }
        for (int i = 0; i < code.length(); i++) {
            char c = code.charAt(i);
            if (c < '0' || c > '9') {
                return false;
            }
        }
        return true;
    }
}
