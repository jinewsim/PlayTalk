package playtalk.client.ui;

import javax.swing.Icon;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.List;
import java.util.stream.Stream;

/** 픽셀 스마일 로고. 작은 창 아이콘에서도 윤곽이 번지지 않도록 그린다. */
record PlayTalkIcon(int size) implements Icon {
    public int getIconWidth() { return size; }
    public int getIconHeight() { return size; }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D a = (Graphics2D) g.create();
        a.translate(x, y);
        a.scale(size / 32.0, size / 32.0);
        a.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
        a.setColor(new Color(0x957CFF));
        a.fillRect(5, 3, 22, 23);
        a.fillRect(2, 6, 28, 17);
        a.fillRect(7, 26, 8, 3);
        a.fillRect(7, 29, 4, 3);
        a.setColor(Color.WHITE);
        a.fillRect(8, 10, 4, 6);
        a.fillRect(20, 10, 4, 6);
        a.fillRect(12, 18, 8, 3);
        a.dispose();
    }

    private static Image render(int size) {
        BufferedImage image = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        new PlayTalkIcon(size).paintIcon(null, g, 0, 0);
        g.dispose();
        return image;
    }

    static final List<Image> WINDOW_ICONS = Stream.of(16, 20, 24, 32, 48, 64, 128, 256)
            .map(PlayTalkIcon::render).toList();
}
