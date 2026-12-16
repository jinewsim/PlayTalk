package playtalk.client.game.games;

import playtalk.client.game.GameSessionInfo;
import playtalk.client.game.GameWindow;
import playtalk.client.ui.Theme;
import playtalk.client.ui.components.FlatButton;
import playtalk.common.Message;

import javax.swing.DefaultListModel;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.SwingConstants;
import javax.swing.Timer;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GridLayout;
import java.util.HashSet;
import java.util.Set;

/**
 * 시간 맞추기 (다인용). 목표 시간에 가장 가깝게 STOP을 누르면 승리.
 * 화면의 타이머는 처음 몇 초만 보이고 이후에는 숨겨진다. 실제 기록은 서버가 잰다.
 */
public class TimingWindow extends GameWindow {

    private final JLabel targetLabel = new JLabel(" ", SwingConstants.CENTER);
    private final JLabel clock = new JLabel("준비", SwingConstants.CENTER);
    private final FlatButton stop = new FlatButton("Click!").radius(14);
    private final DefaultListModel<String> board = new DefaultListModel<>();
    private final JList<String> list = new JList<>(board);
    private final JPanel center = new JPanel(new BorderLayout(0, 12));
    private final Set<String> stopped = new HashSet<>();
    private Timer ticker;
    private long startNanos;
    private long targetMs = 10_000;
    private long visibleMs = 3_000;

    public TimingWindow(JFrame owner, GameSessionInfo session) {
        super(owner, session, 460, 600);
        targetLabel.setFont(Theme.font(14));
        targetLabel.setForeground(Theme.TEXT_MUTED);
        clock.setFont(Theme.pixel(48));
        clock.setForeground(Theme.TEXT);
        stop.setFont(Theme.bold(20));
        stop.setPreferredSize(new Dimension(0, 64));
        stop.setEnabled(false);
        stop.addActionListener(e -> pressStop());

        list.setFont(Theme.font(13));
        list.setBackground(Theme.SURFACE_LOW);
        list.setFocusable(false);
        list.setFixedCellHeight(26);

        JPanel top = new JPanel(new BorderLayout(0, 4));
        top.setOpaque(false);
        top.add(targetLabel, BorderLayout.NORTH);
        top.add(clock, BorderLayout.CENTER);

        center.setOpaque(false);
        center.add(top, BorderLayout.NORTH);
        center.add(stop, BorderLayout.CENTER);
        center.add(list, BorderLayout.SOUTH);
        content.add(center);
    }

    @Override
    public void onStart(Message start) {
        targetMs = start.getLong("target", 10_000);
        visibleMs = start.getLong("visibleMs", 3_000);
        targetLabel.setText(String.format("목표: 정확히 %.0f초에 Click!  (타이머는 %.0f초 뒤 사라집니다)",
                targetMs / 1000.0, visibleMs / 1000.0));
        refreshBoard();
        setStatus("곧 시작합니다...");
        if (isSpectator()) {
            // 관전: 중간에 들어왔으면 지금 단계부터 보여 준다
            stopped.addAll(start.getList("stopped"));
            refreshBoard();
            if ("RUNNING".equals(start.get("phase"))) {
                begin(start.getLong("elapsedMs", 0));
            } else if (start.has("count")) {
                clock.setText(start.get("count"));
                clock.setForeground(Theme.WARNING);
            }
        }
    }

    @Override
    public void onState(Message state) {
        switch (state.get("event")) {
            case "COUNTDOWN" -> {
                clock.setText(state.get("count"));
                clock.setForeground(Theme.WARNING);
            }
            case "RUNNING" -> begin(0);
            case "STOPPED" -> {
                stopped.add(state.get("nickname"));
                refreshBoard();
            }
            case "LEFT" -> {
                stopped.add(state.get("nickname"));
                refreshBoard();
            }
            case "REVEAL" -> reveal(state);
            default -> {
            }
        }
    }

    /** @param elapsedMs 이미 흐른 시간 (관전자가 중간에 들어온 경우) */
    private void begin(long elapsedMs) {
        startNanos = System.nanoTime() - elapsedMs * 1_000_000;
        clock.setForeground(Theme.TEXT);
        stop.setEnabled(!isSpectator());
        setStatus(isSpectator() ? "관전 중 · 누가 가장 가깝게 누를까요?" : "지금이라고 생각될 때 Click!");
        ticker = new Timer(30, e -> {
            long elapsed = (System.nanoTime() - startNanos) / 1_000_000;
            clock.setText(elapsed < visibleMs ? String.format("%.2f", elapsed / 1000.0) : "?.??");
        });
        ticker.start();
    }

    private void pressStop() {
        if (isSpectator()) return;
        stop.setEnabled(false);
        session.send(session.action().put("action", "STOP"));
        if (ticker != null) ticker.stop();
        clock.setText("Click!");
        setStatus("다른 사람을 기다리는 중...");
    }

    private void reveal(Message state) {
        if (ticker != null) ticker.stop();
        stop.setEnabled(false);
        JPanel table = new JPanel(new GridLayout(0, 1));
        table.setBackground(Theme.SURFACE_LOW);
        table.setBorder(Theme.padding(8, 12));
        table.add(recordRow("순위", "닉네임", "기록", "오차", Theme.TEXT_SUBTLE, true));
        int rank = 1;
        for (String[] r : state.getTable("records")) {
            long t = Long.parseLong(r[1]);
            long diff = Long.parseLong(r[2]);
            String name = r[0] + (r[0].equals(session.myNickname()) ? " (나)" : "");
            table.add(t < 0
                    ? recordRow("-", name, "기록 없음", "-", Theme.TEXT_SUBTLE, false)
                    : recordRow(String.valueOf(rank), name, String.format("%.3f초", t / 1000.0),
                            String.format("%.3f초", diff / 1000.0), rank++ == 1 ? Theme.PRIMARY_DARK : Theme.TEXT, false));
        }
        // 더 누를 일이 없는 버튼과 대기 명단을 치우고, 그 자리에 기록표를 위쪽에 붙여 놓는다
        center.remove(stop);
        center.remove(list);
        JPanel holder = new JPanel(new BorderLayout());
        holder.setOpaque(false);
        holder.add(table, BorderLayout.NORTH);
        center.add(holder, BorderLayout.CENTER);
        center.revalidate();
        center.repaint();
        clock.setText("결과");
    }

    /** 기록표 한 줄. 순위·기록·오차는 폭을 고정해 줄을 맞추고, 닉네임은 남은 폭에 맞춰 줄인다 */
    private static JPanel recordRow(String rank, String name, String time, String diff, Color color, boolean heading) {
        JPanel numbers = new JPanel(new GridLayout(1, 2, 8, 0));
        numbers.setOpaque(false);
        numbers.add(cell(time, heading ? Theme.font(12) : Theme.pixel(14), color, SwingConstants.RIGHT));
        numbers.add(cell(diff, heading ? Theme.font(12) : Theme.pixel(14), color, SwingConstants.RIGHT));
        numbers.setPreferredSize(new Dimension(168, 26));

        JLabel rankLabel = cell(rank, heading ? Theme.font(12) : Theme.pixel(14), color, SwingConstants.CENTER);
        rankLabel.setPreferredSize(new Dimension(30, 26));
        JLabel nameLabel = cell(name, heading ? Theme.font(12) : Theme.semibold(14), color, SwingConstants.LEFT);
        if (!heading) nameLabel.setToolTipText(name);

        JPanel row = new JPanel(new BorderLayout(10, 0));
        row.setOpaque(false);
        row.add(rankLabel, BorderLayout.WEST);
        row.add(nameLabel, BorderLayout.CENTER);
        row.add(numbers, BorderLayout.EAST);
        return row;
    }

    private static JLabel cell(String text, Font font, Color color, int align) {
        JLabel label = new JLabel(text, align);
        label.setFont(font);
        label.setForeground(color);
        return label;
    }

    private void refreshBoard() {
        board.clear();
        for (String p : session.players()) {
            board.addElement("  " + (stopped.contains(p) ? "[완료] " : "[대기] ") + p + (p.equals(session.myNickname()) ? " (나)" : ""));
        }
    }

    @Override
    protected void onGameEnded() {
        if (ticker != null) ticker.stop();
        stop.setEnabled(false);
    }
}
