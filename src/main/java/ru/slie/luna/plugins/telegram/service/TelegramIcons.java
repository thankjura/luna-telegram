package ru.slie.luna.plugins.telegram.service;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

/**
 * Shared monochrome mask icon for Telegram across profile menu, admin menu, and channel column header.
 */
public final class TelegramIcons {
    private static final String SVG =
            "<svg xmlns=\"http://www.w3.org/2000/svg\" viewBox=\"0 0 24 24\" fill=\"currentColor\">"
                    + "<path d=\"M21.94 4.2a1.2 1.2 0 0 0-1.26-.19L2.88 11.1a1 1 0 0 0 .06 1.88l4.53 1.54 1.65 5.14a.9.9 0 0 0 1.5.36l2.53-2.54 4.74 3.49a1.2 1.2 0 0 0 1.88-.72l2.45-14.95a1.2 1.2 0 0 0-.28-1.1zM8.8 14.08l8.67-5.51a.3.3 0 0 1 .36.47l-7.17 6.53-.34 3.06-1.52-4.55z\"/>"
                    + "</svg>";

    public static final String TELEGRAM_MASK_ICON = "mask:data:image/svg+xml;base64,"
            + Base64.getEncoder().encodeToString(SVG.getBytes(StandardCharsets.UTF_8));

    private TelegramIcons() {
    }
}
