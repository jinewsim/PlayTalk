package playtalk.client.ui;

import playtalk.client.ui.components.Avatar;
import playtalk.client.ui.components.FlatButton;

import javax.swing.BorderFactory;
import javax.swing.DefaultListModel;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.ListSelectionModel;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.FlowLayout;
import java.awt.GridLayout;
import java.util.List;

/**
 * 방장이 방을 나가기 전에 보여 주는 창.
 * "방장 지정하기"로 다음 방장을 직접 고르거나, "그냥 나가기"로 방장 다음에 들어온 사람에게 자동으로 넘긴다.
 */
public class OwnerLeaveDialog extends JDialog {

    /** newOwner가 빈 문자열이면 "그냥 나가기" (서버가 다음 사람에게 자동으로 넘긴다) */
    public record Result(String newOwner) {
    }

    private static final String CHOICE = "choice";
    private static final String PICK = "pick";

    private Result result;

    /** @param candidates 나를 뺀 방 참여자 (방에 들어온 순서) */
    public OwnerLeaveDialog(JFrame owner, String roomTitle, List<String> candidates) {
        super(owner, "방장 나가기", true);
        CardLayout cards = new CardLayout();
        JPanel root = new JPanel(cards);
        root.setBackground(Theme.SURFACE);
        root.setBorder(Theme.padding(20, 22));
        root.add(buildChoice(roomTitle, candidates, cards, root), CHOICE);
        root.add(buildPick(candidates, cards, root), PICK);
        setContentPane(root);
        setSize(400, 330);
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    // ------------------------------------------------------------------ 1단계: 무엇을 할지 고르기

    private JPanel buildChoice(String roomTitle, List<String> candidates, CardLayout cards, JPanel root) {
        JPanel p = new JPanel(new BorderLayout(0, 14));
        p.setOpaque(false);

        JLabel heading = new JLabel("방장이 나가요");
        heading.setFont(Theme.bold(18));
        heading.setForeground(Theme.TEXT);
        JLabel detail = new JLabel("<html>'" + escape(roomTitle) + "' 방에서 나가기 전에<br>"
                + "다음 방장을 직접 정할 수 있어요.<br>"
                + "정하지 않으면 방장 다음으로 들어온 사람이 자동으로 방장이 돼요.</html>");
        detail.setFont(Theme.font(13));
        detail.setForeground(Theme.TEXT_MUTED);
        JPanel top = new JPanel(new BorderLayout(0, 8));
        top.setOpaque(false);
        top.add(heading, BorderLayout.NORTH);
        top.add(detail, BorderLayout.CENTER);

        FlatButton designate = new FlatButton("방장 지정하기", FlatButton.Style.PRIMARY);
        FlatButton justLeave = new FlatButton("그냥 나가기", FlatButton.Style.SECONDARY);
        FlatButton cancel = new FlatButton("취소", FlatButton.Style.GHOST);
        designate.addActionListener(e -> cards.show(root, PICK));
        justLeave.addActionListener(e -> {
            result = new Result("");
            dispose();
        });
        cancel.addActionListener(e -> dispose());

        JPanel buttons = new JPanel(new GridLayout(3, 1, 0, 8));
        buttons.setOpaque(false);
        buttons.add(designate);
        buttons.add(justLeave);
        buttons.add(cancel);

        p.add(top, BorderLayout.NORTH);
        p.add(buttons, BorderLayout.SOUTH);
        return p;
    }

    // ------------------------------------------------------------------ 2단계: 다음 방장 고르기

    private JPanel buildPick(List<String> candidates, CardLayout cards, JPanel root) {
        JPanel p = new JPanel(new BorderLayout(0, 12));
        p.setOpaque(false);

        JLabel heading = new JLabel("다음 방장을 골라 주세요");
        heading.setFont(Theme.bold(18));
        heading.setForeground(Theme.TEXT);

        DefaultListModel<String> model = new DefaultListModel<>();
        candidates.forEach(model::addElement);
        JList<String> list = new JList<>(model);
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setFixedCellHeight(44);
        list.setBackground(Theme.SURFACE);
        list.setCellRenderer((l, nick, index, selected, focus) -> {
            JLabel label = new JLabel(nick, new Avatar(nick, 30), JLabel.LEFT);
            label.setIconTextGap(10);
            label.setFont(Theme.bold(13));
            label.setForeground(Theme.TEXT);
            label.setOpaque(true);
            label.setBackground(selected ? Theme.SURFACE_HIGH : Theme.SURFACE);
            label.setBorder(Theme.padding(4, 8));
            return label;
        });
        if (!model.isEmpty()) list.setSelectedIndex(0);
        JScrollPane scroll = new JScrollPane(list);
        scroll.setBorder(BorderFactory.createLineBorder(Theme.BORDER_SOFT, 1, true));

        JLabel error = new JLabel(" ");
        error.setForeground(Theme.ERROR);
        error.setFont(Theme.font(12));

        FlatButton back = new FlatButton("뒤로", FlatButton.Style.GHOST);
        FlatButton ok = new FlatButton("지정하고 나가기", FlatButton.Style.PRIMARY);
        back.addActionListener(e -> cards.show(root, CHOICE));
        ok.addActionListener(e -> {
            String picked = list.getSelectedValue();
            if (picked == null) {
                error.setText("다음 방장이 될 사람을 골라 주세요.");
                return;
            }
            result = new Result(picked);
            dispose();
        });
        list.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2 && list.getSelectedValue() != null) ok.doClick();
            }
        });

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(back);
        buttons.add(ok);
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(error, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.SOUTH);

        p.add(heading, BorderLayout.NORTH);
        p.add(scroll, BorderLayout.CENTER);
        p.add(south, BorderLayout.SOUTH);
        return p;
    }

    /** 창을 띄우고 결과를 반환 (취소하면 null) */
    public Result showDialog() {
        setVisible(true);
        return result;
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
