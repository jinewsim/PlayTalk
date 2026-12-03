package playtalk.client.ui;

import playtalk.client.ui.components.FlatButton;
import playtalk.common.Protocol;

import javax.swing.BorderFactory;
import javax.swing.JDialog;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JTextField;
import java.awt.BorderLayout;
import java.awt.Color;
import java.awt.FlowLayout;
import java.awt.GridLayout;

/**
 * 새 채팅방 만들기: 제목, 최대 인원(2~5명), 공개/비밀을 입력받는다.
 * 비밀방을 고르면 비밀번호 칸이 켜진다.
 */
public class CreateRoomDialog extends JDialog {

    /** password는 비밀방일 때만 값이 있다 (공개방은 빈 문자열) */
    public record Result(String title, int max, boolean secret, String password) {
    }

    private static final int DIALOG_WIDTH = 420;
    /** 공개방: 비밀번호 칸이 없다 */
    private static final int HEIGHT_PUBLIC = 400;
    /** 비밀방: 비밀번호 칸이 한 줄 더 있다 */
    private static final int HEIGHT_SECRET = 470;

    private Result result;

    public CreateRoomDialog(JFrame owner) {
        super(owner, "새 채팅방 만들기", true);
        JPanel root = new JPanel(new BorderLayout(0, 14));
        root.setBackground(Theme.SURFACE);
        root.setBorder(Theme.padding(20, 22));

        JLabel heading = new JLabel("새 채팅방 개설");
        heading.setFont(Theme.bold(18));
        heading.setForeground(Theme.TEXT);

        JTextField title = new JTextField();
        title.setFont(Theme.font(14));
        title.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1, true), Theme.padding(8, 10)));

        JPanel maxRow = new JPanel(new GridLayout(1, Protocol.ROOM_MAX_USERS - Protocol.ROOM_MIN_USERS + 1, 6, 0));
        maxRow.setOpaque(false);
        // 인원 선택: 고른 칸만 파랗게 채운 둥근 버튼 (하나만 선택)
        FlatButton[] options = new FlatButton[Protocol.ROOM_MAX_USERS + 1];
        int[] selected = {Protocol.ROOM_MAX_USERS};
        for (int n = Protocol.ROOM_MIN_USERS; n <= Protocol.ROOM_MAX_USERS; n++) {
            int count = n;
            FlatButton b = new FlatButton(n + "명", FlatButton.Style.SOFT);
            b.setFont(Theme.bold(13));
            b.addActionListener(e -> {
                selected[0] = count;
                for (int k = Protocol.ROOM_MIN_USERS; k <= Protocol.ROOM_MAX_USERS; k++) {
                    options[k].setStyle(k == count ? FlatButton.Style.PRIMARY : FlatButton.Style.SOFT);
                }
            });
            maxRow.add(b);
            options[n] = b;
        }
        options[Protocol.ROOM_MAX_USERS].setStyle(FlatButton.Style.PRIMARY);

        // 공개 / 비밀 선택 (인원 선택과 같은 모양)
        FlatButton publicBtn = new FlatButton("공개방", FlatButton.Style.PRIMARY);
        FlatButton secretBtn = new FlatButton("비밀방", FlatButton.Style.SOFT);
        publicBtn.setFont(Theme.bold(13));
        secretBtn.setFont(Theme.bold(13));
        JPanel typeRow = new JPanel(new GridLayout(1, 2, 6, 0));
        typeRow.setOpaque(false);
        typeRow.add(publicBtn);
        typeRow.add(secretBtn);
        boolean[] secret = {false};

        JPasswordField password = new JPasswordField();
        password.setFont(Theme.font(14));
        password.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(Theme.BORDER, 1, true), Theme.padding(8, 10)));
        // 비밀번호 칸은 비밀방을 골랐을 때만 화면에 나온다 (공개방이면 아예 없다)
        JPanel passwordRow = new JPanel(new BorderLayout(10, 0));
        passwordRow.setOpaque(false);
        passwordRow.add(label("비밀번호 (4~20자, 공백 없이)"), BorderLayout.WEST);
        passwordRow.add(password, BorderLayout.CENTER);

        JPanel form = new JPanel(new GridLayout(0, 1, 0, 6));
        form.setOpaque(false);
        form.add(label("방 제목"));
        form.add(title);
        form.add(label("최대 인원"));
        form.add(maxRow);
        form.add(label("공개 설정"));
        form.add(typeRow);

        JLabel error = new JLabel(" ");
        error.setForeground(Theme.ERROR);
        error.setFont(Theme.font(12));

        Runnable applyType = () -> {
            publicBtn.setStyle(secret[0] ? FlatButton.Style.SOFT : FlatButton.Style.PRIMARY);
            secretBtn.setStyle(secret[0] ? FlatButton.Style.PRIMARY : FlatButton.Style.SOFT);
            if (secret[0]) {
                form.add(passwordRow);
            } else {
                form.remove(passwordRow);
                password.setText("");
                error.setText(" ");
            }
            setSize(DIALOG_WIDTH, secret[0] ? HEIGHT_SECRET : HEIGHT_PUBLIC);
            form.revalidate();
            form.repaint();
            if (secret[0]) password.requestFocusInWindow();
        };
        publicBtn.addActionListener(e -> {
            secret[0] = false;
            applyType.run();
        });
        secretBtn.addActionListener(e -> {
            secret[0] = true;
            applyType.run();
        });

        FlatButton cancel = new FlatButton("취소", FlatButton.Style.GHOST);
        FlatButton create = new FlatButton("만들기");
        cancel.addActionListener(e -> dispose());
        Runnable submit = () -> {
            String t = title.getText().trim();
            if (t.isEmpty() || t.length() > Protocol.ROOM_TITLE_MAX_LENGTH) {
                error.setText("방 제목은 1~" + Protocol.ROOM_TITLE_MAX_LENGTH + "자로 입력하세요.");
                return;
            }
            String pw = secret[0] ? new String(password.getPassword()) : "";
            if (secret[0]) {
                String problem = Protocol.validateRoomPassword(pw);
                if (problem != null) {
                    error.setText(problem);
                    return;
                }
            }
            result = new Result(t, selected[0], secret[0], pw);
            dispose();
        };
        create.addActionListener(e -> submit.run());
        title.addActionListener(e -> submit.run());
        password.addActionListener(e -> submit.run());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        buttons.setOpaque(false);
        buttons.add(cancel);
        buttons.add(create);
        JPanel south = new JPanel(new BorderLayout());
        south.setOpaque(false);
        south.add(error, BorderLayout.NORTH);
        south.add(buttons, BorderLayout.SOUTH);

        root.add(heading, BorderLayout.NORTH);
        root.add(form, BorderLayout.CENTER);
        root.add(south, BorderLayout.SOUTH);
        setContentPane(root);
        setSize(DIALOG_WIDTH, HEIGHT_PUBLIC);
        setResizable(false);
        setLocationRelativeTo(owner);
    }

    /** 창을 띄우고 결과를 반환 (취소하면 null) */
    public Result showDialog() {
        setVisible(true);
        return result;
    }

    private static JLabel label(String text) {
        JLabel l = new JLabel(text);
        l.setFont(Theme.bold(12));
        l.setForeground(new Color(0x434655));
        return l;
    }
}
