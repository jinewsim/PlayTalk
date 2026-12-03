package playtalk.client.ui.components;

import javax.swing.Icon;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Component;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Arc2D;
import java.awt.geom.RoundRectangle2D;

/** 비밀 채팅방 표시용 자물쇠 아이콘. 이모지 글꼴에 의존하지 않도록 코드로 그린다. */
public final class LockIcon implements Icon {

    private final int size;
    private final Color color;

    public LockIcon(int size, Color color) {
        this.size = size;
        this.color = color;
    }

    @Override
    public int getIconWidth() {
        return size;
    }

    @Override
    public int getIconHeight() {
        return size;
    }

    @Override
    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D g2 = (Graphics2D) g.create();
        g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g2.translate(x, y);
        g2.scale(size / 20.0, size / 20.0);
        g2.setColor(color);
        // 고리(위쪽 반원 + 양옆 기둥)
        g2.setStroke(new BasicStroke(2.2f, BasicStroke.CAP_BUTT, BasicStroke.JOIN_MITER));
        g2.draw(new Arc2D.Double(5.5, 1.5, 9, 9, 0, 180, Arc2D.OPEN));
        g2.drawLine(5, 6, 5, 9);
        g2.drawLine(15, 6, 15, 9);
        // 몸통
        g2.fill(new RoundRectangle2D.Double(3, 8.5, 14, 10, 3, 3));
        // 열쇠 구멍
        g2.setColor(Color.WHITE);
        g2.fillOval(9, 11, 2, 2);
        g2.fillRect(9, 12, 2, 4);
        g2.dispose();
    }
}
