package playtalk.server.room;

import playtalk.common.MessageType;

import playtalk.common.Message;
import playtalk.server.ClientHandler;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 채팅방 하나.
 * 멤버 목록 변경은 {@link RoomManager}의 잠금 안에서만 일어나고, 외부에는 복사본만 준다.
 */
public class ChatRoom {

    private final int id;
    private final String title;
    private final int maxUsers;
    private final Set<ClientHandler> members = new LinkedHashSet<>();
    /**
     * 서버가 다시 켜진 뒤 아직 다시 접속하지 않은 참여자 닉네임 (입장 순서).
     * 서버가 꺼져도 방에서 빠지지 않도록 참여자 명단을 저장해 두었다가, 그 사람이 다시 로그인하면 자동으로 들어온다.
     * 자리를 지켜 주기 위해 인원 수에는 포함한다.
     */
    private final Set<String> away = new LinkedHashSet<>();
    private volatile String owner;
    /** 비밀방이면 비밀번호의 salt와 해시 (공개방은 null). 비밀번호 원문은 보관하지 않는다 */
    private final String passwordSalt;
    private final String passwordHash;
    /** 닉네임 → 어디까지 읽었는지 (채팅 seq). 방에 있는 사람만 보관한다 */
    private final java.util.Map<String, Long> readSeq = new java.util.LinkedHashMap<>();

    /** 공개 채팅방 */
    ChatRoom(int id, String title, int maxUsers, String owner) {
        this(id, title, maxUsers, owner, null, null);
    }

    /** salt/hash가 있으면 비밀 채팅방 */
    ChatRoom(int id, String title, int maxUsers, String owner, String passwordSalt, String passwordHash) {
        this.id = id;
        this.title = title;
        this.maxUsers = maxUsers;
        this.owner = owner;
        boolean secret = passwordSalt != null && !passwordSalt.isEmpty() && passwordHash != null && !passwordHash.isEmpty();
        this.passwordSalt = secret ? passwordSalt : null;
        this.passwordHash = secret ? passwordHash : null;
    }

    public boolean isSecret() {
        return passwordHash != null;
    }

    /** 입장 비밀번호가 맞는지 (공개방이면 항상 true) */
    boolean checkPassword(String password) {
        return !isSecret() || RoomPassword.verify(passwordSalt, passwordHash, password);
    }

    String passwordSalt() {
        return passwordSalt;
    }

    String passwordHash() {
        return passwordHash;
    }

    /** 이 닉네임의 참여자 (없으면 null) */
    synchronized ClientHandler find(String nickname) {
        for (ClientHandler m : members) {
            if (m.nickname().equals(nickname)) return m;
        }
        return null;
    }

    public int getId() {
        return id;
    }

    public String getTitle() {
        return title;
    }

    public int getMaxUsers() {
        return maxUsers;
    }

    public String getOwner() {
        return owner;
    }

    void setOwner(String owner) {
        this.owner = owner;
    }

    synchronized boolean add(ClientHandler user) {
        return members.add(user);
    }

    synchronized boolean remove(ClientHandler user) {
        readSeq.remove(user.nickname());
        return members.remove(user);
    }

    /** 읽은 위치를 앞으로만 옮긴다. 바뀌었으면 true */
    synchronized boolean markRead(String nickname, long seq) {
        Long old = readSeq.get(nickname);
        if (old != null && old >= seq) return false;
        readSeq.put(nickname, seq);
        return true;
    }

    /** CHAT_READ 메시지: 방 사람들이 각자 어디까지 읽었는지 */
    public synchronized Message readMessage() {
        List<String[]> rows = new ArrayList<>();
        for (ClientHandler m : members) {
            rows.add(new String[]{m.nickname(), String.valueOf(readSeq.getOrDefault(m.nickname(), 0L))});
        }
        return Message.of(MessageType.CHAT_READ).put("roomId", id).putTable("reads", rows);
    }

    /** 참여자 수 (다시 접속하기를 기다리는 사람 포함) */
    public synchronized int size() {
        return members.size() + away.size();
    }

    public synchronized boolean isFull() {
        return size() >= maxUsers;
    }

    // ------------------------------------------------------------------ 다시 접속하기를 기다리는 참여자

    synchronized void addAway(String nickname) {
        away.add(nickname);
    }

    /** 다시 접속을 기다리던 사람이면 명단에서 빼고 true */
    synchronized boolean removeAway(String nickname) {
        return away.remove(nickname);
    }

    synchronized boolean isAway(String nickname) {
        return away.contains(nickname);
    }

    /** 다시 접속하기를 기다리는 사람들 (복사본) */
    public synchronized List<String> awayNames() {
        return new ArrayList<>(away);
    }

    /** 방 참여자 전체의 닉네임 (접속 중인 사람 먼저, 그다음 기다리는 사람). 파일 저장용 */
    synchronized List<String> allNames() {
        List<String> names = new ArrayList<>();
        for (ClientHandler m : members) names.add(m.nickname());
        names.addAll(away);
        return names;
    }

    /** 방장이 나갈 때 다음 방장 후보: 접속 중인 사람 중 먼저 들어온 사람, 없으면 기다리는 사람 중 첫 번째 (아무도 없으면 null) */
    synchronized String successor() {
        if (!members.isEmpty()) return members.iterator().next().nickname();
        return away.isEmpty() ? null : away.iterator().next();
    }

    /** 방 폭파: 기다리는 사람 명단도 비운다 */
    synchronized void clearAway() {
        away.clear();
    }

    public synchronized boolean contains(ClientHandler user) {
        return members.contains(user);
    }

    /** 멤버 목록 복사본 (입장 순서) */
    public synchronized List<ClientHandler> members() {
        return new ArrayList<>(members);
    }

    public void broadcast(Message message) {
        for (ClientHandler m : members()) {
            m.send(message);
        }
    }
}
