package playtalk.client.ui;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.Path2D;

/** 홈 화면 맨 위의 인사말과 전적. 창이 좁으면 글씨와 겹치지 않게 게임패드 그림을 뺀다. */
final class WelcomeBanner extends JPanel {
    WelcomeBanner(String nickname, JLabel stats) {
        setOpaque(false);
        setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
        setBorder(Theme.padding(17, 22));
        setMaximumSize(new Dimension(Integer.MAX_VALUE, 100));
        JLabel hello = new JLabel("반가워요, " + nickname + "님!");
        hello.setFont(Theme.bold(21));
        hello.setForeground(Color.WHITE);
        stats.setFont(Theme.font(13));
        stats.setForeground(Color.WHITE);
        add(hello);
        add(Box.createVerticalStrut(5));
        add(stats);
    }

    @Override protected void paintComponent(Graphics g) {
        Graphics2D a = (Graphics2D) g.create();
        a.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        int w = getWidth(), h = getHeight();
        a.setPaint(new GradientPaint(0, 0, Theme.isDark() ? new Color(0x4836AB) : new Color(0x304CC3),
                w, h, new Color(0x7864EE)));
        a.fillRoundRect(0, 0, w, h, 26, 26);
        if (w > getPreferredSize().width + 145) {
            a.translate(w - 85, h / 2);
            a.setColor(new Color(0xD8CEFF));
            a.fillOval(54, 16, 7, 7);
            a.fillOval(25, -39, 5, 5);
            a.fillPolygon(new int[]{-60,-58,-51,-58,-60,-62,-69,-62},
                    new int[]{-32,-25,-23,-21,-14,-21,-23,-25}, 8);
            a.rotate(-0.22);
            Path2D pad = new Path2D.Double();
            pad.moveTo(-39, -9);
            pad.quadTo(-36, -24, -22, -24);
            pad.lineTo(22, -24);
            pad.quadTo(36, -24, 39, -9);
            pad.lineTo(45, 15);
            pad.quadTo(47, 35, 31, 26);
            pad.lineTo(17, 13);
            pad.lineTo(-17, 13);
            pad.lineTo(-31, 26);
            pad.quadTo(-47, 35, -45, 15);
            pad.closePath();
            a.translate(0, 4);
            a.setColor(new Color(0xAEA0FA));
            a.fill(pad);
            a.translate(0, -4);
            a.setColor(Color.WHITE);
            a.fill(pad);
            a.setColor(new Color(0x493D99));
            a.setStroke(new BasicStroke(6, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            a.drawLine(-29, -4, -13, -4);
            a.drawLine(-21, -12, -21, 4);
            a.setColor(new Color(0xF47693));
            a.fillOval(11, -5, 10, 10);
            a.setColor(new Color(0x7564ED));
            a.fillOval(22, -14, 10, 10);
        }
        a.dispose();
    }
}
