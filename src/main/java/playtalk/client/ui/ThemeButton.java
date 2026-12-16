package playtalk.client.ui;

import playtalk.client.ui.components.FlatButton;

import javax.swing.Icon;
import java.awt.*;

/** 글꼴의 이모지 지원 여부와 무관하게 해와 달을 표시한다. */
final class ThemeButton extends FlatButton implements Icon {
    ThemeButton() {
        super("", Style.DARK);
        setIcon(this);
        setBorder(Theme.padding(6, 9));
        updateLabel();
        addActionListener(e -> {
            Theme.toggle();
            updateLabel();
        });
    }

    private void updateLabel() {
        String label = Theme.isDark() ? "라이트 모드로 전환" : "다크 모드로 전환";
        setToolTipText(label);
        getAccessibleContext().setAccessibleName(label);
    }

    public int getIconWidth() { return 18; }
    public int getIconHeight() { return 18; }

    public void paintIcon(Component c, Graphics g, int x, int y) {
        Graphics2D a = (Graphics2D) g.create();
        a.translate(x, y);
        a.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        if (Theme.isDark()) {
            a.setColor(Theme.WARNING);
            a.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            a.drawOval(5, 5, 8, 8);
            for (int i = 0; i < 8; i++) {
                a.drawLine(9, 1, 9, 2);
                a.rotate(Math.PI / 4, 9, 9);
            }
        } else {
            a.setColor(Theme.PRIMARY_DARK);
            java.awt.geom.Area moon = new java.awt.geom.Area(new java.awt.geom.Ellipse2D.Double(1, 1, 16, 16));
            moon.subtract(new java.awt.geom.Area(new java.awt.geom.Ellipse2D.Double(6, -2, 14, 14)));
            a.fill(moon);
        }
        a.dispose();
    }
}
