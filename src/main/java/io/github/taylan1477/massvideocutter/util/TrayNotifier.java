package io.github.taylan1477.massvideocutter.util;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.awt.*;
import java.awt.image.BufferedImage;

/**
 * Safe desktop system tray notification helper (no-op on unsupported/headless environments).
 */
public final class TrayNotifier {

    private static final Logger logger = LoggerFactory.getLogger(TrayNotifier.class);
    private static TrayIcon trayIcon;

    private TrayNotifier() {}

    public static synchronized void notifyInfo(String title, String message) {
        try {
            if (GraphicsEnvironment.isHeadless() || !SystemTray.isSupported()) {
                return;
            }
            if (trayIcon == null) {
                SystemTray tray = SystemTray.getSystemTray();
                Image image = createDefaultIcon();
                trayIcon = new TrayIcon(image, "MassVideoCutter");
                trayIcon.setImageAutoSize(true);
                tray.add(trayIcon);
            }
            trayIcon.displayMessage(title, message, TrayIcon.MessageType.INFO);
        } catch (Exception e) {
            logger.debug("System tray notification skipped: {}", e.getMessage());
        }
    }

    private static Image createDefaultIcon() {
        BufferedImage img = new BufferedImage(16, 16, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setColor(new Color(255, 165, 0));
        g.fillRoundRect(1, 1, 14, 14, 4, 4);
        g.dispose();
        return img;
    }
}
