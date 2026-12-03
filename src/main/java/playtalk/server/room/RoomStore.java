package playtalk.server.room;

import playtalk.common.Protocol;
import playtalk.server.Log;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 채팅방 목록 파일 (data/rooms.tsv). 서버를 껐다 켜도 만든 채팅방이 남아 있도록 한다.
 * 한 줄에 방 하나: id, 최대 인원, 방장, 비밀번호 salt, 비밀번호 해시, 제목
 * (탭으로 구분, 제목의 탭/줄바꿈은 \t \n으로 적는다. 공개방은 salt/해시가 비어 있다).
 *
 * <p>비밀방이 생기기 전 형식(id, 최대 인원, 방장, 제목 4칸)도 그대로 읽는다. 읽은 방은 공개방이 된다.
 *
 * <p>방 참여자 명단은 같은 폴더의 room_members.tsv에 따로 적는다. 한 줄에 방 하나: id, 닉네임들(탭으로 구분).
 * 서버가 꺼질 때는 참여자를 방에서 빼지 않으므로, 다시 켜면 이 명단대로 방에 남아 있게 된다.
 */
public class RoomStore {

    /** 파일에서 읽은 방 정보. salt/hash가 비어 있으면 공개방 */
    public record Saved(int id, int max, String owner, String title, String salt, String hash) {
    }

    private final Path file;
    private final Path membersFile;

    public RoomStore(Path file) {
        this.file = file;
        this.membersFile = file == null ? null : file.resolveSibling("room_members.tsv");
    }

    /** 저장된 방 참여자 명단: 방 id → 닉네임들 (입장 순서) */
    public synchronized Map<Integer, List<String>> loadMembers() {
        Map<Integer, List<String>> out = new LinkedHashMap<>();
        if (membersFile == null || !Files.exists(membersFile)) return out;
        try {
            for (String line : Files.readAllLines(membersFile, Protocol.CHARSET)) {
                String[] f = line.split("\t");
                if (f.length < 2) continue;
                try {
                    List<String> names = new ArrayList<>();
                    for (int i = 1; i < f.length; i++) {
                        if (!f[i].isEmpty()) names.add(unescape(f[i]));
                    }
                    out.put(Integer.parseInt(f[0]), names);
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException e) {
            Log.error("채팅방 참여자 명단 읽기 실패: %s", e);
        }
        return out;
    }

    public synchronized List<Saved> load() {
        List<Saved> out = new ArrayList<>();
        if (file == null || !Files.exists(file)) return out;
        try {
            for (String line : Files.readAllLines(file, Protocol.CHARSET)) {
                String[] f = line.split("\t", 6);
                try {
                    if (f.length >= 6) {
                        out.add(new Saved(Integer.parseInt(f[0]), Integer.parseInt(f[1]), unescape(f[2]),
                                unescape(f[5]), f[3], f[4]));
                    } else if (f.length == 4) { // 예전 형식
                        out.add(new Saved(Integer.parseInt(f[0]), Integer.parseInt(f[1]), unescape(f[2]),
                                unescape(f[3]), "", ""));
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        } catch (IOException e) {
            Log.error("채팅방 목록 읽기 실패: %s", e);
        }
        return out;
    }

    public synchronized void save(Collection<ChatRoom> rooms) {
        if (file == null) return;
        StringBuilder sb = new StringBuilder();
        for (ChatRoom r : rooms) {
            sb.append(r.getId()).append('\t').append(r.getMaxUsers()).append('\t')
                    .append(escape(r.getOwner())).append('\t')
                    .append(r.isSecret() ? r.passwordSalt() : "").append('\t')
                    .append(r.isSecret() ? r.passwordHash() : "").append('\t')
                    .append(escape(r.getTitle())).append('\n');
        }
        try {
            if (file.getParent() != null) Files.createDirectories(file.getParent());
            Files.writeString(file, sb.toString(), Protocol.CHARSET);
        } catch (IOException e) {
            Log.error("채팅방 목록 저장 실패: %s", e);
        }
        saveMembers(rooms);
    }

    private void saveMembers(Collection<ChatRoom> rooms) {
        if (membersFile == null) return;
        StringBuilder sb = new StringBuilder();
        for (ChatRoom r : rooms) {
            List<String> names = r.allNames();
            if (names.isEmpty()) continue;
            sb.append(r.getId());
            for (String n : names) sb.append('\t').append(escape(n));
            sb.append('\n');
        }
        try {
            if (membersFile.getParent() != null) Files.createDirectories(membersFile.getParent());
            Files.writeString(membersFile, sb.toString(), Protocol.CHARSET);
        } catch (IOException e) {
            Log.error("채팅방 참여자 명단 저장 실패: %s", e);
        }
    }

    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n");
    }

    static String unescape(String s) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char n = s.charAt(++i);
                sb.append(n == 't' ? '\t' : n == 'n' ? '\n' : n);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
