# PlayTalk 통신 프로토콜

## 형식

- TCP, UTF-8, **메시지 한 건 = 한 줄** (`\n`으로 끝남)
- `TYPE<TAB>key=value<TAB>key=value ...`
- 값 안의 `\`, 탭, 줄바꿈은 `\\`, `\t`, `\n`으로 이스케이프 (`Message.encode/decode`가 처리)
- 목록/표 값: 행은 `U+001E`, 열은 `U+001F`로 구분 (`Message.putList/putTable/getList/getTable`)

```
CHAT	text=안녕하세요 :smile:
CHAT	roomId=1	from=민수	text=안녕하세요 :smile:	time=오후 2:14
```

C→S: 클라이언트 → 서버, S→C: 서버 → 클라이언트

## 회원가입 / 접속

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `REGISTER` | C→S | nickname, password | 계정 만들기. 로그인 전에 보낼 수 있는 메시지는 `REGISTER`, `LOGIN`뿐 |
| `REGISTER_OK` | S→C | nickname | 가입 성공. 클라이언트는 같은 연결로 바로 `LOGIN`을 보냄 |
| `REGISTER_FAIL` | S→C | reason | 형식 오류(닉네임 1~12자, 비밀번호 4~20자), 이미 가입된 닉네임 |
| `LOGIN` | C→S | nickname, password | |
| `LOGIN_OK` | S→C | nickname | 성공. 바로 이어서 `ROOM_LIST`, `USER_LIST`, `FRIEND_LIST` 전송. 접속이 끊기기 전에 참여하던 방이 있으면 이어서 그 방마다 `ROOM_JOINED`(restored=`true`) |
| `LOGIN_FAIL` | S→C | reason | 가입되지 않은 닉네임, 비밀번호 틀림, 이미 접속 중인 계정 |
| `ACCOUNT_DELETE` | C→S | password | 회원 탈퇴. 비밀번호를 다시 확인하고 계정·친구 관계·받은/보낸 요청·전적을 삭제. 게임 중에는 불가 |
| `ACCOUNT_DELETED` | S→C | (없음) | 탈퇴 완료. 서버가 이어서 연결을 끊음 (방에서는 완전히 퇴장) |
| `ACCOUNT_DELETE_FAIL` | S→C | reason | 비밀번호 틀림, 게임 중 |
| `LOGOUT` | C→S | | 정상 종료 |
| `USER_LIST` | S→C | users(목록) | 접속자 변동 시 전체에게 |

## 채팅방

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `ROOM_LIST` | S→C | rooms(표: id, title, current, max, owner, secret `true`/`false`) | 방 변동 시 전체에게. 비밀방도 목록에는 보인다 |
| `ROOM_CREATE` | C→S | title, max(2~5), secret(선택, `true`면 비밀방), password(비밀방일 때. 4~20자, 공백 불가) | 만든 사람은 자동 입장 + 방장. 비밀번호는 salt + SHA-256 해시로만 저장 |
| `ROOM_JOIN` | C→S | roomId, password(비밀방일 때. 방장 본인은 생략 가능) | 해당 채팅방에 참여. 기존 참여 채팅방은 유지. 비밀번호가 없거나 틀리면 `ROOM_FAIL` |
| `ROOM_LEAVE` | C→S | roomId(선택), newOwner(선택) | roomId가 있으면 해당 방만 퇴장, 생략하면 참여 중인 모든 방에서 퇴장. 방장이 newOwner로 방에 있는 사람을 지정하면 그 사람이 새 방장, 지정하지 않으면 방장 다음으로 들어온 사람이 자동으로 방장. 지정한 사람이 방에 없거나 방장이 아닌 사람이 지정하면 `ERROR`만 오고 나가지 않는다. 마지막 사람이 나가 방이 비면 방은 폭파(삭제)되어 목록에서 사라진다 |
| `ROOM_JOINED` | S→C | roomId, title, max, owner, secret, history, historyUpTo, restored | restored=`true`면 클라이언트나 서버가 꺼졌다가 다시 로그인하면서 원래 방으로 자동으로 돌아온 것 (클라이언트는 화면을 바꾸지 않고 알리기만 함) |
| `ROOM_LEFT` | S→C | roomId | |
| `ROOM_DELETE` | C→S | roomId | 방장만. 방을 없앤다. 다른 참여자가 있으면 모두 내보내는 "방 폭파"(그 사람들에게 `ROOM_DESTROYED`, 방장 본인에게는 `ROOM_LEFT`). 채팅방은 data/rooms.tsv에 저장되어 서버를 다시 켜도 남는다 |
| `ROOM_KICK` | C→S | roomId, target | 방장만(공개방, 비밀방 모두). 참여자를 강제퇴장. 방장 자신은 불가. 다시 들어오는 것은 막지 않는다 |
| `ROOM_KICKED` | S→C | roomId, title | 방장이 나를 강제퇴장시킴. 이어서 `ROOM_LEFT`는 오지 않는다 |
| `ROOM_DESTROYED` | S→C | roomId, title | 방장이 방을 폭파함. 이어서 `ROOM_LEFT`는 오지 않는다 |
| `ROOM_MEMBERS` | S→C | roomId, owner, members(표: nickname, status `IDLE`/`IN_GAME`/`OFFLINE`) | 방 인원/상태 변동 시 방 전체에게. `games`(표: 게임 이름, 대표 참가자, 참가자 전체 — 기권하거나 나간 사람은 빠짐)는 그 방에서 진행 중인 게임 — 클라이언트가 "관전하기" 버튼을 보여 주는 데 씀. `OFFLINE`은 서버가 다시 켜진 뒤 아직 다시 로그인하지 않은 참여자 (인원 수에 포함, 방장이 퇴출·방장 지정 가능) |
| `ROOM_FAIL` | S→C | reason | 인원 초과 등 |

서버를 끌 때는 참여자를 방에서 빼지 않습니다. 방 참여자 명단은 `data/room_members.tsv`(한 줄에 방 id, 닉네임들)에 참여자가 바뀔 때마다 저장되고,
서버를 다시 켜면 명단의 사람들은 `OFFLINE` 참여자로 남아 있다가 로그인하면 자동으로 그 방에 다시 들어갑니다.
접속 중인 사람이 모두 나가도 `OFFLINE` 참여자가 남아 있으면 방은 폭파되지 않습니다. 클라이언트만 꺼진 경우(창 닫기, 로그아웃, 연결 끊김)에도 방에서 나가지 않고 `OFFLINE` 참여자로 남습니다.

## 채팅

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `CHAT` | C→S | roomId, text | 메시지를 보낼 채팅방 지정 |
| `CHAT` | S→C | roomId, seq, from, text, time | 해당 채팅방 참여자에게만 전달. seq는 방마다 1부터 늘어나는 번호 |
| `CHAT_HISTORY_REQUEST` | C→S | roomId, upTo | 해당 채팅방의 이전 대화 요청 |
| `CHAT_HISTORY` | S→C | roomId, messages(표: from, text, time) | |
| `CHAT_READ` | C→S | roomId, seq | 이 번호까지 읽음 (방을 열 때, 보고 있는 방에 새 메시지가 올 때) |
| `CHAT_READ` | S→C | roomId, reads(표: nickname, seq) | 방 사람들이 각자 어디까지 읽었는지. 입장 시와 변동 시 방 전체에게 |
| `SYSTEM` | S→C | text | 입장/퇴장, 게임 시작/결과 안내 |
| `WHISPER` | C→S | target, text | 귓속말. 접속 중인 사람에게만 (채팅방과 무관). 자기 자신·접속하지 않은 사람이면 `ERROR` |
| `WHISPER` | S→C | from, to, text, time | 받는 사람과 보낸 사람에게만. 파일에 저장하지 않음 |
| `TYPING` | C→S | roomId, typing(`true`/`false`) | 입력 중 / 그만. 입력하는 동안 3초마다 `true`를 다시 보내고, 5초 동안 입력이 없거나 보내면 `false` |
| `TYPING` | S→C | roomId, nickname, typing | 같은 방의 다른 사람에게 그대로 전달 (서버는 상태를 저장하지 않음). 받는 쪽은 7초 동안 소식이 없으면 표시를 지움 |
| `ERROR` | S→C | text | 요청 거부 사유 |

이모티콘 이름: `smile laugh wink sad angry surprised heart gg` (`common/Emoticons.NAMES`)

## 1:1 게임 초대

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `GAME_INVITE` | C→S | target, game, roomId | roomId: 신청한 채팅방(방 밖이면 -1). 두 사람이 여러 방에 함께 있으면 이 방의 게임이 됨. 같은 방에 있거나 **친구**여야 함 (친구는 채팅방 밖에서도 가능). 둘 다 게임/초대/대기실 중이 아니어야 함 |
| `GAME_INVITE` | S→C | inviteId, from, game, timeout | 받는 사람에게 |
| `GAME_INVITE_REPLY` | C→S | inviteId, accept(true/false) | |
| `GAME_INVITE_RESULT` | S→C | inviteId, from, target, game, result | result: `PENDING`(보낸 사람에게) / `ACCEPTED` / `DECLINED` / `TIMEOUT`(15초) / `CANCELLED` |
| `GAME_INVITE_CANCEL` | C→S | inviteId | 초대를 보낸 사람만 취소 가능. 결과는 `GAME_INVITE_RESULT`의 `CANCELLED`로 양쪽에 전달 |

## 다인용 게임 대기실

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `LOBBY_OPEN` | C→S | game, roomId | 지정한 채팅방에 대기실 열기 (방당 1개), 연 사람이 호스트 |
| `LOBBY_JOIN` / `LOBBY_LEAVE` | C→S | lobbyId | 호스트가 나가면 대기실이 닫힘 |
| `LOBBY_START` | C→S | lobbyId | 호스트만, 최소 인원 이상일 때 |
| `LOBBY_STATE` | S→C | lobbyId, roomId, game, host, min, max, players(목록) | 방 전체에게 |
| `LOBBY_CLOSED` | S→C | lobbyId, roomId, reason | `STARTED` 또는 닫힌 이유 |

## 게임 진행 (모든 게임 공통)

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `GAME_START` | S→C | sessionId, game, players(목록), roomId + 게임별 값 | 친구끼리 방 밖에서 하는 게임은 roomId=-1 |
| `GAME_ACTION` | C→S | sessionId + 게임별 값 | |
| `GAME_STATE` | S→C | sessionId, game + 게임별 값 | |
| `GAME_END` | S→C | sessionId, game, results(표: nickname, `WIN`/`LOSS`/`DRAW`), summary, chatOpen | 기권으로 참가자가 한 명 이하로 남았으면 chatOpen=`false`. 클라이언트는 채팅 입력을 막는다 |
| `GAME_LEAVE` | C→S | sessionId | 기권. 연결이 끊긴 경우도 같은 처리. 이미 끝난 게임이면 결과 창을 닫았다는 뜻으로, 그 게임 채팅에서만 빠진다 |
| `GAME_CHAT` | C→S | sessionId, text | 게임에 남아 있는 참가자만 보낼 수 있음 (관전자와 기권한 사람은 `ERROR`). 게임이 끝난 뒤에도 참가자는 계속 보낼 수 있음 (서버가 최근 100게임의 참가자를 기억, 모르는 게임은 `ERROR`). 최대 200자 |
| `GAME_CHAT` | S→C | sessionId, from, text, time (+ notice, open) | 그 게임에 남아 있는 참가자와 관전자에게 (기권한 사람은 제외). 끝난 게임에서 누가 창을 닫으면 notice=`true`(from은 빈 값)로 알리고, 대화할 참가자가 한 명 이하로 남으면 open=`false` |
| `GAME_SPECTATE` | C→S | roomId, target | 관전. 나와 target이 그 채팅방에 있고, target의 게임이 그 방에서 시작한 게임이어야 함. 게임 중인 사람은 관전 불가 |
| `GAME_START` (관전) | S→C | 위 `GAME_START` + spectator=`true` + 게임별 "지금 상태" | 관전을 시작한 사람에게만. 이후 `GAME_STATE`, `GAME_CHAT`, `GAME_END`를 참가자와 똑같이 받음 |
| `GAME_SPECTATE_LEAVE` | C→S | sessionId | 관전 그만하기. 관전 중에 그 방을 나가거나 연결이 끊겨도 같은 처리 |
| `GAME_SPECTATORS` | S→C | sessionId, spectators(목록) | 관전자가 바뀔 때 참가자와 관전자에게 |

플레이어가 나가면 `GAME_STATE event=LEFT nickname=...`이 전송되고, 1명만 남으면 그 사람이 승리합니다.

### 틱택토 `TIC_TAC_TOE`
- START: `x`, `o`, `board`(9자, `.`=빈칸), `turn` (초대한 사람이 X 선공). 관전자에게는 지금의 `board`, `turn`
- ACTION: `cell` (0~8, 왼쪽 위부터)
- STATE: `board`, `turn`, `last`, `lastBy`

### 가위바위보 `ROCK_PAPER_SCISSORS`
- START: `limit`(초). 관전자: + `remainingMs`(남은 시간), `chosen`(이미 고른 사람 목록)
- ACTION: `choice` = `ROCK` / `PAPER` / `SCISSORS`
- STATE: `event=CHOSEN nickname` (누가 골랐는지만), `event=REVEAL choices(표: nickname, choice)` (`NONE`=시간 초과)

### 시간 맞추기 `TIMING` (2~5명)
- START: `target`(ms, 5000), `visibleMs`(타이머가 보이는 시간), `countdown`(초). 관전자: + `phase`(`COUNTDOWN`/`RUNNING`), `count` 또는 `elapsedMs`, `stopped`(누른 사람 목록)
- ACTION: `action=STOP`
- STATE: `event=COUNTDOWN count` → `event=RUNNING` → `event=STOPPED nickname` → `event=REVEAL records(표: nickname, elapsedMs, diffMs)` (-1 = 기록 없음)
- 시간은 서버가 `RUNNING`을 보낸 순간부터 `STOP`을 받은 순간까지 잽니다.

### 폭탄 돌리기 `BOMB` (2~5명)
- START: (게임별 값 없음). 관전자: `holder`, `passes`, `danger`(곧 터지는 상태인지), `left`(나간 사람 목록)
- ACTION: `action=PASS`, `target`
- STATE: `event=HOLDER nickname from passes` → `event=DANGER` → `event=EXPLODE nickname`

## 친구

| 타입 | 방향 | key | 설명 |
|---|---|---|---|
| `FRIEND_REQUEST` | C→S | target | 가입된 사용자에게 요청 (오프라인이어도 가능, 다음 로그인 때 확인). 상대가 이미 나에게 요청했다면 바로 친구가 됨 |
| `FRIEND_REQUEST` | S→C | from | 받는 사람이 접속 중이면 실시간 알림 |
| `FRIEND_REPLY` | C→S | from, accept(true/false) | 받은 요청에 수락/거절. 거절은 보낸 사람에게 따로 알리지 않음 |
| `FRIEND_REMOVE` | C→S | target | 친구 삭제 (양쪽 모두에서 삭제), 또는 내가 보낸 요청 취소 |
| `FRIEND_LIST` | S→C | friends(표: nickname, online), received(목록), sent(목록) | 로그인 시, 친구 관계가 바뀔 때, 친구가 접속/종료할 때 관련된 사람에게 전체 목록을 다시 보냄 |
| `FRIEND_NOTICE` | S→C | text, error | 친구 관련 안내. `error=true`면 요청 거부 사유 (없는 사용자, 이미 친구, 자기 자신 등) |

## 전적

| 타입 | 방향 | key |
|---|---|---|
| `STATS_REQUEST` | C→S | nickname(생략 시 본인) |
| `STATS` | S→C | nickname, win, loss, draw, games(표: game, win, loss, draw) |
| `ROOM_STATS_REQUEST` | C→S | roomId |
| `ROOM_STATS` | S→C | roomId, users(표: nickname, win, loss, draw) |
| `RANKING_REQUEST` | C→S | (없음) |
| `RANKING` | S→C | users(표: nickname, win, loss, draw) |
| `VERSUS_STATS_REQUEST` | C→S | opponent | 특정 상대와의 1:1 전적 요청 |
| `VERSUS_STATS` | S→C | opponent, users(표: nickname, win, loss, draw) | 해당 상대와의 1:1 전적 반환 |