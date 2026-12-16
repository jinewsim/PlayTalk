package playtalk.client.ui;

import javax.swing.JButton;
import javax.swing.JComponent;
import javax.swing.plaf.ComponentUI;
import javax.swing.plaf.basic.BasicScrollBarUI;
import java.awt.Dimension;
import java.awt.Graphics;
import java.awt.Graphics2D;
import java.awt.Rectangle;
import java.awt.RenderingHints;

/** Metal의 고정 그라데이션 대신 현재 테마 색으로 스크롤바를 그린다. */
public final class ThemedScrollBarUI extends BasicScrollBarUI {
    public static ComponentUI createUI(JComponent component) {
        return new ThemedScrollBarUI();
    }

    private JButton spacer() {
        JButton button = new JButton();
        button.setPreferredSize(new Dimension(0, 0));
        button.setFocusable(false);
        return button;
    }

    @Override protected JButton createDecreaseButton(int orientation) { return spacer(); }
    @Override protected JButton createIncreaseButton(int orientation) { return spacer(); }

    @Override protected void paintTrack(Graphics g, JComponent c, Rectangle r) {
        g.setColor(Theme.BACKGROUND);
        g.fillRect(r.x, r.y, r.width, r.height);
    }

    @Override protected void paintThumb(Graphics g, JComponent c, Rectangle r) {
        if (r.isEmpty() || !c.isEnabled()) return;
        Graphics2D a = (Graphics2D) g.create();
        a.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        a.setColor(isDragging || isThumbRollover() ? Theme.TEXT_SUBTLE : Theme.BORDER);
        a.fillRoundRect(r.x + 2, r.y + 2, r.width - 4, r.height - 4, 6, 6);
        a.dispose();
    }
}
