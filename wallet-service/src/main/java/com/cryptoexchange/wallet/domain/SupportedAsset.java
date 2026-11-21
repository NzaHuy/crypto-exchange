package com.cryptoexchange.wallet.domain;

import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Whitelisted cryptocurrency assets supported by the wallet service. */
public enum SupportedAsset {
    BTC,
    ETH,
    SOL,
    USDT;

    private static final Set<String> NAMES =
            Arrays.stream(values()).map(Enum::name).collect(Collectors.toUnmodifiableSet());

    /**
     * Checks if the given asset symbol string is a supported asset.
     *
     * @param asset asset name (case-insensitive)
     * @return true if supported, false otherwise
     */
    public static boolean isSupported(String asset) {
        if (asset == null || asset.isBlank()) {
            return false;
        }
        return NAMES.contains(asset.trim().toUpperCase(Locale.ROOT));
    }

    /**
     * Parses an asset string to SupportedAsset enum if valid.
     *
     * @param asset asset name
     * @return optional containing the SupportedAsset enum or empty if unsupported
     */
    public static Optional<SupportedAsset> fromString(String asset) {
        if (!isSupported(asset)) {
            return Optional.empty();
        }
        return Optional.of(valueOf(asset.trim().toUpperCase(Locale.ROOT)));
    }
}
