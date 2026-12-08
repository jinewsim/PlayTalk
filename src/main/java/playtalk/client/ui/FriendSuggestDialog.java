package playtalk.client.ui;

import playtalk.client.ui.components.Avatar;
import playtalk.client.ui.components.FlatButton;

import javax.swing.BorderFactory;
import javax.swing.Box;
import javax.swing.BoxLayout;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * 방을 나가거나 폭파하기 전에 보여 주는 창. 방에 남는 사람을 쭉 보여 주고,
 * 아직 친구가 아닌 사람 오른쪽의 "+" 버튼으로 바로 친구 요청을 보낼 수 있다 (이미 친구면 "이미 친구" 표시).
 * <ul>
 *   <li>{@link Mode#LEAVE}: 왼쪽 [취소], 오른쪽 [나가기]</li>
 *   <li>{@link Mode#OWNER_LEAVE}: 방장이 나갈 때. 사람을 눌러 양도할 사람을 고르면 [양도하고 나가기], 아니면 [그냥 나가기] (취소는 왼쪽)</li>
 *   <li>{@link Mode#BLOW}: 왼쪽 [취소], 오른쪽 [폭파하기]. 사람을 눌러 고르면 폭파 대신 [양도하고 나가기]도 쓸 수 있다</li>
 * </ul>
 * 창을 닫으면 취소로 본다.
 */
public class FriendSuggestDialog extends JDialog {

    public enum Mode { LEAVE, OWNER_LEAVE, BLOW }

    /** 참여자의 친구 관계 */
    public enum Relation { NONE, FRIEND, PENDING }

    public record Row(String nickname, Relation relation) {
    }

    /** 확인한 결과. newOwner는 양도할 사람 (그냥 나가기/폭파면 빈 문자열. 폭파 창에서 양도를 고르면 폭파하지 않는다) */
    public record Result(String newOwner) {
    }

    private Result result;
    private String selected;
    private final List<JPanel> rowPanels = new ArrayList<>();
    private final List<String> rowNames = new ArrayList<>();

    /**
     * @param question  "방을 나가시겠습니까?" 같은 질문
     * @param info      질문 아래 설명 (없으면 빈 문자열)
     * @param rows      나를 뺀 방 참여자와 친구 관계
     * @param onRequest "+"를 눌렀을 때 친구 요청을 보내는 동작
     */
    public FriendSuggestDialog(JFrame owner, Mode mode, String question, String info,
                               List<Row> rows, Consumer<String> onRequest) {
        super(owner, mode == Mode.BLOW ? "방 폭파" : "방 나가기", true);
        JPanel root = new JPanel(new BorderLayout(0, 12));
        root.setBackground(Theme.SURFACE);
        root.setBorder(Theme.padding(20, 22));

        JLabel heading = new JLabel(question);
        heading.setFont(Theme.bold(18));
        heading.setForeground(Theme.TEXT);
        StringBuilder text = new StringBuilder("<html><body style='width:340px'>");
        if (!info.isEmpty()) text.append(escape(info)).append("<br>");
        if (mode == Mode.OWNER_LEAVE) {
            text.append("다음 방장이 될 사람을 눌러 고르면 그 사람에게 방장을 넘기고 나가요. ")
                    .append("고르지 않고 나가면 방장 다음으로 들어온 사람이 방장이 돼요.<br>");
        } else if (mode == Mode.BLOW) {
            text.append("폭파하지 않고 싶다면 다음 방장이 될 사람을 눌러 골라 방장을 넘기고 나갈 수도 있어요.<br>");
        }
        text.append("친구가 아닌 사람은 오른쪽 + 버튼으로 친구 요청을 보낼 수 있어요.</body></html>");
        JLabel detail = new JLabel(text.toString());
        detail.setFont(Theme.font(13));
        detail.setForeground(Theme.TEXT_MUTED);
        JPanel top = new JPanel(new BorderLayout(0, 8));
        top.setOpaque(false);
        top.add(heading, BorderLayout.NORTH);
        top.add(detail, BorderLayout.CENTER);

        JPanel list = new JPanel();
        list.setOpaque(false);
        list.setLayout(new BoxLayout(list, BoxLayout.Y_AXIS));
        FlatButton transfer = new FlatButton("양도하고 나가기",
                mode == Mode.BLOW ? FlatButton.Style.SECONDARY : FlatButton.Style.PRIMARY);
        transfer.setEnabled(false);
        for (Row r : rows) {
            JLabel name = new JLabel(r.nickname(), new Avatar(r.nickname(), 30), JLabel.LEFT);
            name.setIconTextGap(10);
            name.setFont(Theme.bold(13));
            name.setForeground(Theme.TEXT);

            JPanel right = new JPanel(new BorderLayout());
            right.setOpaque(false);
            if (r.relation() == Relation.NONE) {
                FlatButton add = new FlatButton("+", FlatButton.Style.SECONDARY);
                add.setFont(Theme.bold(15));
                add.setToolTipText("친구 요청 보내기");
                add.setPreferredSize(new Dimension(40, 28));
                add.addActionListener(e -> {
                    onRequest.accept(r.nickname());
                    right.removeAll();
                    right.add(statusLabel("요청 보냄", Theme.PRIMARY_DARK), BorderLayout.CENTER);
                    right.revalidate();
                    right.repaint();
                });
                right.add(add, BorderLayout.CENTER);
            } else {
                right.add(statusLabel(r.relation() == Relation.FRIEND ? "이미 친구" : "요청 중", Theme.TEXT_SUBTLE),
                        BorderLayout.CENTER);
            }

            JPanel row = new JPanel(new BorderLayout(8, 0));
            row.setOpaque(true);
            row.setBackground(Theme.SURFACE);
            row.setBorder(Theme.padding(4, 6));
            row.add(name, BorderLayout.CENTER);
            row.add(right, BorderLayout.EAST);
            row.setMaximumSize(new Dimension(Integer.MAX_VALUE, row.getPreferredSize().height));
            if (mode != Mode.LEAVE) { // 방장이 나가거나 폭파할 때는 사람을 눌러 다음 방장으로 고를 수 있다
                row.setCursor(java.awt.Cursor.getPredefinedCursor(java.awt.Cursor.HAND_CURSOR));
                row.addMouseListener(new java.awt.event.MouseAdapter() {
                    @Override
                    public void mousePressed(java.awt.event.MouseEvent e) {
                        // 누르는 순간 선택 (mouseClicked는 누른 채 조금만 움직여도 안 들어와서 쓰지 않는다)
                        // 같은 사람을 다시 누르면 선택 해제
                        selected = r.nickname().equals(selected) ? null : r.nickname();
                        for (int i = 0; i < rowPanels.size(); i++) {
                            rowPanels.get(i).setBackground(rowNames.get(i).equals(selected) ? Theme.SURFACE_HIGH : Theme.SURFACE);
                        }
                        transfer.setEnabled(selected != null);
                        transfer.setText(selected == null ? "양도하고 나가기" : selected + " 님에게 양도하고 나가기");
                    }
                });
            }
            rowPanels.add(row);
            rowNames.add(r.nickname());
            list.add(row);
            list.add(Box.createVerticalStrut(2));
        }
        JPanel listBox = new JPanel(new BorderLayout());
        listBox.setBackground(Theme.SURFACE);
        listBox.add(list, BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(listBox);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER_SOFT, 1, true));
        scroll.getViewport().setBackground(Theme.SURFACE);
        // 한 줄 약 42px, 5줄까지 보이고 그 이상은 스크롤
        scroll.setPreferredSize(new Dimension(10, 14 + 42 * Math.min(Math.max(rows.size(), 1), 5)));

        FlatButton cancel = new FlatButton("취소", FlatButton.Style.GHOST);
        cancel.addActionListener(e -> dispose());
        // 취소는 왼쪽, 나머지 선택지는 오른쪽
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        if (mode == Mode.OWNER_LEAVE) {
            FlatButton plain = new FlatButton("그냥 나가기", FlatButton.Style.SECONDARY);
            plain.addActionListener(e -> {
                result = new Result("");
                dispose();
            });
            transfer.addActionListener(e -> {
                result = new Result(selected);
                dispose();
            });
            buttons.add(plain);
            buttons.add(transfer);
        } else {
            if (mode == Mode.BLOW) {
                transfer.addActionListener(e -> {
                    result = new Result(selected);
                    dispose();
                });
                buttons.add(transfer);
            }
            FlatButton go = new FlatButton(mode == Mode.BLOW ? "폭파하기" : "나가기", FlatButton.Style.PRIMARY);
            go.addActionListener(e -> {
                result = new Result("");
                dispose();
            });
            buttons.add(go);
        }
        JPanel bottom = new JPanel(new BorderLayout());
        bottom.setOpaque(false);
        bottom.add(cancel, BorderLayout.WEST);
        bottom.add(buttons, BorderLayout.EAST);

        root.add(top, BorderLayout.NORTH);
        root.add(scroll, BorderLayout.CENTER);
        root.add(bottom, BorderLayout.SOUTH);
        setContentPane(root);
        setResizable(false);
        pack();
        setSize(Math.max(getWidth(), 440), getHeight());
        setLocationRelativeTo(owner);
    }

    /** 창을 띄우고 결과를 반환 (취소하거나 창을 닫으면 null) */
    public Result showDialog() {
        setVisible(true);
        return result;
    }

    private static JLabel statusLabel(String text, java.awt.Color color) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.font(12));
        l.setForeground(color);
        return l;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
