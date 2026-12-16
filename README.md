# PlayTalk

> 실시간 다인용 채팅과 미니게임을 함께 즐기는 Java 소켓 메신저
> 네트워크 프로그래밍[B] 텀프로젝트 · 팀원: 심유진, 신지현

![홈 화면](docs/images/main.png)

| 개발 언어 | GUI | 통신 | 동시 처리 | 데이터 저장 |
|---|---|---|---|---|
| Java 17+ | Swing | TCP `Socket` / `ServerSocket` | 클라이언트별 스레드 + 동기화 | 서버 측 파일(계정·친구·전적 CSV, 채팅 로그) |

외부 라이브러리 없이 JDK만으로 동작합니다.

---

## 실행 방법

### IntelliJ IDEA (추천)
1. `File > Open`에서 이 폴더를 엽니다. Maven 프로젝트로 인식됩니다.
2. `src/main/java/playtalk/server/ServerMain.java`를 실행합니다. 서버는 기본 포트 **9090**에서 시작합니다.
3. `src/main/java/playtalk/client/ClientMain.java`를 실행합니다. 여러 번 실행하면 여러 사용자로 테스트할 수 있습니다.
   - 클라이언트를 여러 개 띄우려면 `Run > Edit Configurations > Modify options > Allow multiple instances`를 체크합니다.

### 스크립트 (IDE 없이)
| | Windows | macOS / Linux |
|---|---|---|
| 서버 | `run-server.bat [포트]` | `./run-server.sh [포트]` |
| 클라이언트 | `run-client.bat` | `./run-client.sh` |

다른 컴퓨터에서 접속할 때는 로그인 화면의 서버 주소에 서버 PC의 IP를 입력합니다(예: `192.168.0.12:9090`). 서버 PC 방화벽에서 해당 포트를 열어 두어야 합니다.

### 서버 테스트
```bash
javac -encoding UTF-8 -d out/classes $(find src/main/java -name '*.java')
javac -encoding UTF-8 -d out/test -cp out/classes src/test/java/playtalk/ServerSmokeTest.java
java -cp out/classes:out/test playtalk.ServerSmokeTest      # Windows는 ':' 대신 ';'
```
가짜 클라이언트 5명으로 회원가입·로그인부터 친구, 게임, 연결 끊김, 서버 재시작 후 데이터 유지까지 155개 항목을 검사합니다. 서버 코드를 고친 뒤 push 전에 돌려 주세요.

---

## 기능 구현 현황

### 필수 기능
- [x] 회원가입 / 로그인: 닉네임 + 비밀번호(4~20자). 비밀번호는 salt + SHA-256 해시로만 저장(`data/accounts.csv`), 같은 계정 중복 접속 거부
- [x] 로그아웃 / 회원 탈퇴: 상단 **계정** 메뉴. 탈퇴는 비밀번호를 다시 확인하고 계정·친구·전적을 모두 삭제한 뒤 로그인 화면으로 돌아감
- [x] 전체 접속자 목록 실시간 반영
- [x] 실시간 채팅 (같은 방에만 전달)
- [x] 다중 채팅방: 여러 채팅방에 동시에 참여 가능. 방별 채팅 및 참여 상태 유지
- [x] 읽지 않은 메시지 표시: 현재 보고 있지 않은 채팅방의 새 메시지 수 표시
- [x] 읽음 표시: 내가 보낸 마지막 메시지 아래에 읽은 사람 표시 ("민수님이 읽음", 모두 읽으면 "모두 읽음")
- [x] 귓속말: 채팅 입력창에 `/w 닉네임 내용`(또는 `/귓`), 받은 귓속말에 답장은 `/r 내용`. 참여자·접속자·온라인 친구를 우클릭해 **귓속말 보내기**도 가능. 채팅방과 상관없이 접속 중인 한 사람에게만 가고, 보라색 말풍선으로 표시(대화 기록 파일에는 저장하지 않음)
- [x] 친구 추가 편의: 참여자 목록의 **+** 버튼은 아직 친구가 아닌 사람에게만 표시. 방을 나가기 전·방장이 폭파하기 전에 남는 사람 목록 창이 뜨고, 친구가 아닌 사람은 오른쪽 **+** 버튼으로 바로 요청 (이미 친구면 "이미 친구" 표시, 모두 친구면 창 생략). 방장이 나갈 때는 같은 창에서 사람을 눌러 **양도하고 나가기** 또는 **그냥 나가기**, 폭파는 [취소 / 폭파하기]
- [x] 게임 채팅·관전: 내가 보낸 말은 오른쪽, 게임이 끝나도 창이 열려 있는 동안 참가자끼리 채팅 가능, 채팅방에서 게임이 진행 중이면 위쪽에 **관전하기** 버튼 표시
- [x] 입력 중 표시: 같은 방 사람이 글을 쓰고 있으면 입력창 아래에 "민수 님이 입력 중..." 표시 (3명 이상이면 "3명이 입력 중...")
- [x] 공개방 / 비밀방: 방을 만들 때 고른다. 둘 다 채팅방 목록에 보이고(비밀방은 자물쇠 표시), 비밀방은 비밀번호(4~20자)를 입력해야 입장한다. 비밀번호는 해시로만 저장하고, 방장 본인은 입력하지 않아도 된다
- [x] 방장: 방을 만든 사람. 방장은 방 참여자 목록의 **퇴출** 버튼으로 참여자를 강제퇴장시킬 수 있고(공개방·비밀방 모두), 방을 **폭파**(남은 참여자를 모두 내보내고 방 삭제)할 수 있다
- [x] 방 메뉴(채팅방 목록 우클릭): 방에 있으면 **채팅방 나가기**, 방장이면 **채팅방 폭파**가 더 보인다(방에 없는 방은 메뉴 없이 클릭으로 입장). 마지막 사람이 나가면 방이 자동으로 폭파된다(나가기 전에 안내). 나가기를 누르지 않고 프로그램이나 서버를 끄면 방이 그대로 남는다
- [x] 방장이 나갈 때: **방장 지정하기**로 다음 방장을 고르거나, **그냥 나가기**를 하면 방장 다음으로 들어온 사람이 자동으로 방장이 된다
- [x] 클라이언트나 서버를 껐다 켜도 방 참여 유지: 창을 닫거나 로그아웃할 때, 또는 서버가 꺼질 때 방에 있던 사람은 방에서 빠지지 않고(`data/room_members.tsv`), 다시 로그인하면 원래 있던 방들로 자동으로 돌아간다(비밀방도 비밀번호 없이). 돌아오기 전까지는 참여자 목록에 **오프라인**으로 보이고 자리도 그대로 남는다. 방장은 오프라인 참여자도 퇴출하거나 다음 방장으로 지정할 수 있다
- [x] 이모티콘: 이미지 이모티콘, 텍스트와 섞어서 한 말풍선에 입력 순서대로 표시
- [x] 1:1 게임 초대: 상대 선택, 수락/거절, 15초 응답 제한, 게임 중이거나 초대 대기 중이면 중복 신청 불가
  - 같은 방 사람, 또는 **친구에게는 채팅방에 들어가지 않고도** 신청 가능 (홈 화면·친구 탭의 대결 버튼). 방 밖 대결은 방 전적에 넣지 않고 개인 전적에만 기록
  - 게임 선택은 게임별 카드 화면에서 고름
  - 신청 후 대기 창에 남은 시간 표시, 보낸 사람은 **신청 취소** 가능 (`GAME_INVITE_CANCEL`)
- [x] 틱택토: 서버가 턴, 좌표 유효성, 승리·무승부 판정
- [x] 가위바위보: 두 사람이 모두 고르면 서버가 판정 (10초 제한), 손 모양 그림으로 표시
- [x] **다인용 게임: 시간 맞추기 (2~5명)**, 채팅방 단위 대기실
- [x] 게임 중 상대가 나가거나 연결이 끊기면 감지해서 기권 처리

### 추가 기능
- [x] 게임 전적: 승/패/무, 승률, 게임별 기록. 서버를 다시 켜도 유지(`data/stats.csv`)
- [x] 재대결: 게임 종료 창에 **재대결 / 전적 보기 / 닫기** 버튼
  - 1:1 게임은 같은 상대에게 같은 게임으로 다시 초대 (초대 흐름 재사용)
  - 다인용 게임은 같은 게임의 대기실을 다시 엶
  - 새 게임이 시작되면 이전 결과 창은 자동으로 닫힘
  - **전적 보기**는 그 채팅방에서 한 게임의 전적만 보여줌 (서버를 끄면 초기화)
- [x] 채팅 기록 저장 및 재입장 시 불러오기 선택
  - 대화를 서버 파일(`data/chat/`)에 저장하고, 방에 다시 들어올 때 이전 대화(최근 50개)를 불러올지 고름
  - 방이 삭제되면(마지막 사람이 나감) 불러오기는 불가, 파일 기록만 남음
- [x] 다인용 게임: **폭탄 돌리기 (2~5명)** — 폭발 시각은 서버만 알고, 터지기 3초 전에 경고 효과
- [x] 랭킹: 전체 사용자 승률순 (3판 이상만 표시)
- [x] 친구: 닉네임으로 친구 요청, 수락/거절, 보낸 요청 취소, 친구 삭제
  - 오른쪽 사이드바 **[친구 | 접속자]** 탭. 친구는 온라인/오프라인으로 나눠 표시하고 접속·종료가 실시간 반영
  - 상대가 오프라인이어도 요청 가능 (다음 로그인 때 확인), 서로 요청하면 바로 친구
  - 접속자 목록에서 우클릭으로 친구 요청, 친구 옆 **삭제** 버튼(또는 우클릭)으로 삭제 (확인 창)
  - 서버를 다시 켜도 유지(`data/friends.csv`)
- [x] 홈 화면: 채팅방에 들어가기 전 가운데 영역에 내 전적, 온라인 친구(바로 대결), 열려 있는 채팅방(바로 입장, 참여 중인 방은 가득 차도 **열기**, 새 방 만들기), 랭킹 TOP 3 표시
- [x] 다크 / 라이트 모드: 로그인 화면과 상단의 해·달 버튼으로 전환. 선택한 모드는 다음에 켤 때도 유지(`사용자 폴더/.playtalk/theme`)
- [x] 1:1 상대 전적 조회: 특정 상대와 진행한 1:1 게임의 승/패/무 기록을 별도로 조회
- [x] 채팅방별 게임 대기실 관리: 대기실을 채팅방과 연결해 해당 채팅방의 대기실 정보만 표시
- [x] 게임 중 채팅: 게임 창 오른쪽의 채팅으로 **게임 참가자끼리만** 대화 (채팅방 채팅과 따로). 게임이 끝나도 창이 열려 있는 동안 계속 대화할 수 있고, 상대가 모두 나가면 입력이 막힌다
- [x] 관전: 같은 채팅방 사람이 그 방에서 하고 있는 게임을 볼 수 있다
  - 방 참여자 목록에서 **게임 중**인 사람을 고르면 아래 버튼이 **관전하기**로 바뀐다 (또는 그 사람을 더블클릭)
  - 게임 도중에 들어가도 지금 상황(틱택토 판, 폭탄을 가진 사람, 남은 시간 등)부터 보여 주고, 결과도 함께 본다
  - 관전자는 게임 입력을 할 수 없고, 게임 채팅은 볼 수만 있다. 참가자 창 위쪽에 관전 중인 사람이 표시된다
  - 방 밖에서 친구끼리 하는 게임, 다른 방에서 시작한 게임은 관전할 수 없다. 관전 중에 그 방을 나가면 관전도 끝난다

<details>
<summary>화면 더 보기</summary>

| 로그인 | 채팅방 |
|---|---|
| ![](docs/images/login.png) | ![](docs/images/chat.png) |

| 대결 신청 | 다인용 게임 대기실 |
|---|---|
| ![](docs/images/invite.png) | ![](docs/images/lobby.png) |

| 틱택토 | 가위바위보 | 시간 맞추기 |
|---|---|---|
| ![](docs/images/tictactoe.png) | ![](docs/images/rps.png) | ![](docs/images/timing.png) |

</details>

---

## 프로젝트 구조

```
src/main/java/playtalk/
├── common/                  서버·클라이언트 공용
│   ├── Message              메시지 1건 (한 줄 텍스트로 직렬화)
│   ├── MessageType          메시지 종류 (프로토콜 목록)
│   ├── GameType             게임 목록 (이름, 최소/최대 인원)
│   ├── Protocol             포트, 인원 제한 등 상수
│   └── Emoticons            이모티콘 코드 (:smile: 등)
│
├── server/
│   ├── ServerMain           실행 진입점
│   ├── PlayTalkServer       accept 루프, 매니저 연결, 로그인/접속 종료
│   ├── ClientHandler        클라이언트 1명 = 스레드 1개 (수신 루프, 동기화된 송신)
│   ├── MessageRouter        메시지 타입 → 처리 함수
│   ├── UserManager          접속자, 같은 계정 중복 접속 검사
│   ├── account/             AccountStore (회원 계정, 비밀번호 해시 저장)
│   ├── friend/              FriendStore (친구 관계·요청 파일 저장), FriendManager (요청·수락·삭제, 접속 상태 알림)
│   ├── room/                ChatRoom, RoomManager (방 생성·입장·퇴장·채팅), ChatHistory (대화 저장·불러오기)
│   ├── game/                GameManager (초대·대기실·세션), GameSession (게임 공통 틀)
│   │   └── games/           TicTacToeGame, RockPaperScissorsGame, TimingGame, BombGame
│   └── stats/               StatsStore (전적 파일 저장)
│
└── client/
    ├── ClientMain           실행 진입점
    ├── net/ServerConnection 소켓 수신 스레드 → Swing 스레드로 메시지 전달
    ├── ui/                  LoginDialog(로그인/회원가입), MainFrame(3단), RoomListPanel, ChatPanel, MemberPanel, FriendPanel, HomePanel(홈 화면),
    │                        CreateRoomDialog, StatsDialog, RankingDialog, Theme(색·글꼴, 팝업 메뉴 모양),
    │                        Dialogs(테마에 맞춘 알림·확인·비밀번호 확인 창)
    │   └── components/      FlatButton, RoundedPanel, Avatar, HandIcon(가위바위보 손), ScaledImageIcon
    └── game/                GameController (초대·대기실·게임 창 관리), GameWindow (게임 창 공통 틀, 재대결 버튼)
        │                    GameChoiceDialog (게임 선택 카드), InviteDialog (받은 초대),
        │                    WaitingDialog (보낸 초대 대기·취소), LobbyDialog (다인용 대기실)
        └── games/           TicTacToeWindow, RpsWindow, TimingWindow, BombWindow

src/main/resources/
├── emoticons/               이모티콘 이미지
├── fonts/                   Pretendard, Galmuri11 글꼴과 라이선스
├── games/                   게임 선택 카드 그림
└── hands/                   가위바위보 손 그림 (rock, paper, scissors)
```

## 구조 설명

```
 [Client]                                          [Server]
 Swing 화면 ◀─ EDT ─ 수신 스레드 ◀── TCP ──  ClientHandler 스레드 (1명당 1개)
     │                                              │ MessageRouter
     └──── ServerConnection.send() ───── TCP ──▶    ├─ RoomManager  (채팅방·채팅)
                                                    ├─ GameManager  (초대·대기실·게임 세션·타이머)
                                                    └─ StatsStore   (전적 파일)
```

- **프로토콜**: 메시지 한 건 = 한 줄. `TYPE\tkey=value\tkey=value`. 자세한 내용은 [docs/PROTOCOL.md](docs/PROTOCOL.md)
- **서버 권한(Server-authoritative)**: 턴, 좌표 검사, 승패 판정, 시간 측정은 모두 서버가 합니다. 클라이언트는 입력을 보내고 받은 상태를 그리기만 합니다.
- **동시성**
  - 클라이언트마다 수신 스레드 1개. 송신은 `synchronized`로 여러 스레드에서 안전하게 호출
  - 채팅방 상태는 `RoomManager`가, 게임 상태는 `GameManager`가 각자 잠금으로 보호
  - 잠금 순서 규칙: `RoomManager` 잠금 안에서는 `GameManager`를 호출하지 않음 (교착 상태 방지)
  - 게임 타이머(초대 만료, 가위바위보 제한 시간, 시간 맞추기)는 `ScheduledExecutorService` 하나에서 실행
- **클라이언트**: 수신 스레드가 `SwingUtilities.invokeLater`로 리스너를 호출하므로 리스너 안에서 바로 화면을 고쳐도 안전합니다.

## 새 게임 추가하기 (예: 폭탄 돌리기 -> 완료)

게임은 인원 수와 상관없이 같은 틀(`GameSession` / `GameWindow`)을 씁니다. 파일 2개를 만들고 3군데에 한 줄씩 추가하면 됩니다.


1. **`common/GameType`**에 상수 추가
   ```java
   BOMB("폭탄 돌리기", 2, 5),   // 최대 인원이 2보다 크면 자동으로 대기실 방식
   ```
2. **서버** `server/game/games/BombGame.java`: `GameSession` 상속
   ```java
   public class BombGame extends GameSession {
       public BombGame(String id, List<Participant> players, GameContext ctx) { super(id, GameType.BOMB, players, ctx); }
       @Override public void start() { /* 첫 턴, schedule(this::explode, 랜덤 ms) */ }
       @Override public void onAction(Participant from, Message action) { /* 폭탄 넘기기 */ }
   }
   ```
   그리고 `GameRegistry` 생성자에 `register(GameType.BOMB, BombGame::new);` 추가
3. **클라이언트** `client/game/games/BombWindow.java`: `GameWindow` 상속 (`onStart`, `onState` 구현)
   그리고 `GameWindowRegistry`에 `FACTORIES.put(GameType.BOMB, BombWindow::new);` 추가

초대(신청 취소 포함), 대기실, 게임 시작/종료, 기권, 연결 끊김, 전적 기록, 재대결은 공통 코드가 처리합니다.

## 디자인 변경 시

색과 글꼴은 `client/ui/Theme.java`에 모여 있습니다. 디자인이 바뀌면 이 파일부터 수정하세요.

- 색은 `pair(라이트, 다크)`로 두 모드의 값을 함께 정합니다. 화면 코드에 `new Color(...)`를 직접 쓰면 다른 모드에서 글씨가 안 보일 수 있으니 `Theme`의 색을 씁니다.
- 글꼴은 `src/main/resources/fonts/`의 Pretendard(본문)와 Galmuri11(게임 결과·숫자)입니다. 둘 다 SIL Open Font License이며 라이선스 파일을 함께 넣었습니다.

- 알림·확인 창은 `JOptionPane` 대신 **`Dialogs`**를 씁니다. 기본 창은 앱 디자인과 맞지 않아서 둥근 아이콘·버튼으로 된 창을 따로 만들었습니다.
  ```java
  Dialogs.alert(this, Dialogs.Kind.WARNING, "제목", "설명");
  if (Dialogs.confirm(this, Dialogs.Kind.DANGER, "삭제할까요?", "되돌릴 수 없어요.", "삭제")) { ... }
  String pw = Dialogs.password(this, Dialogs.Kind.DANGER, "정말 탈퇴할까요?", "비밀번호를 입력하세요.", "탈퇴하기");
  ```
  `DANGER`(삭제·탈퇴 등 되돌릴 수 없는 동작)는 확인 버튼이 빨간색입니다. Enter = 확인, Esc = 취소.
- 버튼은 `FlatButton`(PRIMARY, SECONDARY, GHOST, SOFT, DANGER, DARK)을 씁니다. 기본 `JButton`/`JToggleButton`은 쓰지 않습니다.
- 팝업 메뉴(계정 메뉴, 우클릭 메뉴) 모양은 `Theme.install()`에서 한 번에 지정합니다.

## 협업 규칙

- `main`은 항상 실행되는 상태로 유지합니다.
- 작업은 `feature/기능이름` 브랜치에서 하고 Pull Request로 합칩니다.
- 프로토콜(메시지 종류, key)을 바꾸면 `docs/PROTOCOL.md`도 함께 수정합니다.
- 제안서와 달라진 점은 [docs/CHANGES.md](docs/CHANGES.md)에 기록합니다(최종 보고서 작성용).
