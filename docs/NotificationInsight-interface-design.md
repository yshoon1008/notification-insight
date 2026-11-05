# NotificationInsight 공통 모델 및 연결 인터페이스 설계서

| 항목 | 내용 |
| --- | --- |
| 버전 | 1.0 |
| 작성일 | 2026-11-05 |
| 기준 | [기능 명세서](./NotificationInsight-specification.md) · [화면 흐름](./NotificationInsight-screen-flow.md) · [DB 설계](./NotificationInsight-database-design.md) |
| 범위 | 모델·호출 경계·입출력·순서·오류·취소 계약 |
| 후속 작업 | 설계 일관성 검토·담당별 작업 분해·공유본 뼈대 준비 |

코드는 인터페이스 형태를 설명하는 선언 예시다. 모델의 필드 의미는 이 문서, 저장 열·제약은 DB 설계, 화면 복귀는 화면 흐름 설계를 따른다. 개인 구현 진행과 실행 결과는 로컬 기록으로 관리한다.

## 1. 공통 기준

1. UI는 ViewModel의 상태와 콜백을 사용한다. Room·Firebase·알림 리스너를 직접 호출하지 않는다.
2. 모든 개인 데이터 요청은 인증으로 확인한 사용자 문맥에 묶는다.
3. 화면에 보이는 상태와 명령의 저장 결과를 구분한다.
4. 수집 중단은 명령 접수 시 즉시 적용한다. DB 저장 실패로 접수를 다시 열지 않는다.
5. 모든 새 프로세스는 OFF다. 기동 OFF 초기화 성공과 이후 사용자 시작이 필요하다.
6. 게시·제거·삭제의 순서를 한 쓰기 조정 경로에서 보장한다.
7. 분석기는 불변 입력을 계산하는 순수 Kotlin 경계다. DB·인증·화면에 접근하지 않는다.
8. 읽기 결과는 빈 데이터·오류를 구분하고, 같은 집계의 수치를 따로 조합하지 않는다.
9. 원문·비밀번호·토큰은 경로·로그·오류 문자열에 넣지 않는다.

### 1.1 연결 구조

```mermaid
flowchart LR
    UI["Compose"] --> VM["ViewModel"]
    VM --> SESSION["SessionController"]
    VM --> CONTROL["CollectionController"]
    VM --> REPO["기록 · 규칙 · 요약 Repository"]
    AUTH["Firebase 어댑터"] --> SESSION
    SESSION --> CONTROL
    PLATFORM["알림 리스너 어댑터"] --> CAPTURE["NotificationCapturePort"]
    VM --> ENV["권한 · 앱 목록 포트"]
    CONTROL --> ENV
    CAPTURE --> CONTROL
    CONTROL --> WRITER["쓰기 조정기"]
    REPO -->|"변경"| WRITER
    REPO -->|"조회"| STORE
    WRITER --> STORE["Room 저장 경계"]
    STORE -->|"분석 대상"| RUNNER["AnalysisRunner"]
    RUNNER --> ANALYZER["ImportanceAnalyzer"]
    RUNNER --> WRITER
```

쓰기 조정기·AnalysisRunner·인증 어댑터는 내부 연결 구현이다. 화면에 노출하는 공통 기능 인터페이스와 분리한다. 분석 계산은 Room 트랜잭션 밖에서 수행한다.

## 2. 식별자와 기본 타입

### 2.1 식별자

| 타입 | 필드·단위 | 계약 |
| --- | --- | --- |
| UserContext | ownerUid, contextId | 현재 인증 문맥. contextId는 실행 중 생성하는 불투명 식별자 |
| RecordRef | ownerUid, recordId | 하나의 소유 기록 |
| KeywordRef | ownerUid, keywordId | 하나의 소유 키워드 |
| PackageName | 문자열 | 표시명 대신 사용하는 앱 식별자 |
| RequestId | 문자열 | 명령 접수 식별자. DB의 control_revision과 다름 |
| QueryId | 문자열 | 화면 구독·조회 세대 식별자 |
| CollectionSessionId | 문자열 | 현재 연속 수집 구간. 영속 복원하지 않음 |
| EpochMillis | Long | 표시·기간 필터용 Unix 밀리초 |
| DurationMillis | Long, 0 이상 | 선택 기능의 유효 관측 경과 시간 |

ID는 원문에서 만들지 않는다. recordId·keywordId는 생성 후 재사용하지 않는다.

UserContext는 인증 연결 계층이 발급한다. 화면이 임의 UID로 생성한 문맥을 신뢰하지 않는다. 같은 UID여도 로그아웃·재로그인·인증 문맥 교체 시 contextId를 바꾼다. 같은 인증 문맥의 토큰 갱신·화면 재생성만으로는 바꾸지 않는다.

과거 문맥에서 이미 접수한 쓰기가 허용되는 경우 결과는 원래 ownerUid에만 반영한다. 새 요청과 화면 표시에는 현재 contextId까지 확인한다.

### 2.2 열거값

| 타입 | 값 |
| --- | --- |
| AppImportance | LOW · NORMAL · HIGH |
| KeywordDirection | INCREASE · DECREASE |
| AutoImportance | IMPORTANT · NORMAL · REVIEW |
| UserImportance | IMPORTANT · NORMAL |
| AnalysisStatus | WAITING · RUNNING · COMPLETED · FAILED · EXCLUDED |
| ReactionState | CLICK · DISMISSED · OTHER · UNOBSERVED |
| PeriodFilter | ALL · TODAY · LAST_7_DAYS · LAST_30_DAYS |
| StatisticsPeriod | TODAY · LAST_7_DAYS · LAST_30_DAYS |
| TypeScope | ALL · BASIC |
| FinalFilter | ALL · IMPORTANT · NORMAL · REVIEW · UNCLASSIFIED |
| ArchiveArea | IMPORTANT · REVIEW |
| SetupOrigin | AFTER_AUTH · HOME · SETTINGS |

저장용 식별값과 화면의 한국어 표시 문구를 구분한다. 미분류는 점수·일반 판정을 대신 넣은 값이 아니라 유효한 최종 판정이 없다는 뜻이다.

## 3. 상태와 명령 결과

### 3.1 조회 상태

```kotlin
sealed interface LoadState<out T> {
    data object Loading : LoadState<Nothing>
    data class Content<T>(val value: T) : LoadState<T>
    data class Error(val error: AppError) : LoadState<Nothing>
}
```

- 정상 빈 목록은 Content(emptyList()), 상세 대상 없음은 Content(null)이다.
- 정상 0건 집계는 값이 채워진 요약 객체다. 조회 실패와 섞지 않는다.
- 오류 뒤 재시도는 같은 현재 문맥·조회 조건으로 새 구독을 시작한다.
- UI가 이전 데이터를 유지한다면 같은 인증 문맥·상대 조회 조건의 결과만 허용하고 이전 기준 날짜·시간대·집계 시각을 표시한다. 10.3절처럼 실제 기간이 달라진 결과는 현재 범위의 결과로 취급하지 않는다.

현재 상태는 읽기 전용 StateFlow로 공개한다. StateFlow는 중간 값을 모두 전달하는 이벤트 큐가 아니므로, 클릭·제거·삭제 명령을 상태 스트림에 흘려 처리하지 않는다. [Kotlin StateFlow 문서](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.flow/-state-flow/)

### 3.2 명령

```kotlin
sealed interface CommandResult<out T> {
    data class Applied<T>(val value: T) : CommandResult<T>
    data class Rejected(val reason: Rejection) : CommandResult<Nothing>
    data object Superseded : CommandResult<Nothing>
    data class Failed(val error: AppError) : CommandResult<Nothing>
}

interface CommandTicket<T> {
    val requestId: String
    suspend fun awaitResult(): CommandResult<T>
}
```

쓰기 메서드는 호출마다 requestId가 있는 티켓을 즉시 반환한다. 티켓 발급 자체는 접수 성공이 아니다. 문맥·입력 검증과 큐 공간 예약을 같은 동기 접수 지점에서 처리하며, 일반 명령은 예약 성공 시 순서를 등록한다. 접수 실패는 이미 완료된 Rejected 또는 Failed 티켓으로 반환한다. UI는 awaitResult로 처리 결과를 기다린다. 유효한 수집 중단은 큐 예약에 실패해도 티켓 반환 전에 새 이벤트 접수를 차단한다.

| 결과 | 의미 | UI 처리 |
| --- | --- | --- |
| Applied | 해당 명령이 정한 저장·도메인 효과 완료 | 현재 문맥·요청일 때만 완료 처리·이동 |
| Rejected | 입력·현재 조건·대상 등으로 실행하지 않음 | 해당 입력·상태에 안내 |
| Superseded | 더 최신 요청·문맥으로 대체됨 | 오래된 성공·실패 안내·이동을 하지 않음 |
| Failed | 필요한 작업을 확정하지 못함 | 오류·해당 작업의 재시도 제공 |

Failed가 이미 수행한 즉시 중지를 취소한다는 뜻은 아니다. 실제 수집 상태는 CollectionController의 상태를 따른다. 일반 저장은 커밋 전 Applied를 반환하지 않는다. 커밋 여부를 확인할 수 없는 실패도 Failed이며, 롤백·무변경을 가정해 신규 생성이나 이벤트를 자동 재전송하지 않는다. 먼저 실제 데이터를 재조회한다.

최신 요청 비교는 같은 대상·제어 그룹에 한정한다. 수집 제어의 새 중지는 이전 시작을 대체하지만, 다른 키워드나 다른 기록의 정상 변경 명령을 무효화하지 않는다.

### 3.3 오류

AppError는 code·retryable·필요한 입력 필드 식별자만 공개한다. 사용자 문구는 UI에서 매핑하고 원시 예외·SQL·원문을 공개 모델에 넣지 않는다.

| 분류 | 예시 |
| --- | --- |
| 입력·대상 거절 | INVALID_INPUT · DUPLICATE_KEYWORD · NOT_FOUND |
| 문맥·조건 거절 | STALE_CONTEXT · NOT_INITIALIZED · PERMISSION_REQUIRED · NO_SELECTED_APPS · NOT_ANALYZABLE |
| 인증 오류 | AUTHENTICATION_FAILED · AUTH_STATE_UNAVAILABLE |
| 플랫폼 실행 오류 | SETTINGS_UNAVAILABLE. 알림 접근 설정과 일반 설정을 모두 열 수 없는 경우 |
| 저장 오류 | READ_FAILED · WRITE_FAILED · START_PERSIST_FAILED · STOP_PERSIST_FAILED · INITIALIZATION_FAILED |
| 처리 오류 | ANALYSIS_FAILED · COMMAND_QUEUE_UNAVAILABLE · CAPTURE_QUEUE_UNAVAILABLE · DATA_INVALID |
| 개발용 미연결 | IMPLEMENTATION_UNAVAILABLE. scaffold·샘플의 미연결 명령에만 사용하며 실제 저장 결과로 취급하지 않음 |

예상 가능한 입력·대상 문제는 Rejected로, 저장·인증·처리 실패는 Failed로 구분한다. 과거 분석 결과의 미반영은 내부 정상 폐기이며 사용자에게 저장 실패로 알리지 않는다.

Rejection은 code와 선택적인 입력 필드 식별자를 가진다. 인증 요청이 이미 진행 중이면 BUSY로 거부한다. 사용자에게 원시 예외를 보여 주는 자유 형식 문자열은 넣지 않는다.

### 3.4 명령 접수와 큐 실패

| 지점 | 계약 |
| --- | --- |
| 검증 실패 | 완료된 Rejected 티켓. STALE_CONTEXT·INVALID_INPUT·BUSY 등 현재 원인 공개 |
| 일반 명령의 큐 포화·닫힘·작업자 부재 | 완료된 Failed(COMMAND_QUEUE_UNAVAILABLE) 티켓. 새 DB 변경·활성 연결·삭제 억제·장벽 없음 |
| 유효한 중지·로그아웃 | 큐 예약보다 먼저 최신 제어 요청·OFF·접수 차단·구간 종료 적용. 후속 저장 실패도 이 효과 유지 |
| 중지의 저장 접수 실패 | Failed와 STOP 종류의 ControlWriteFailure를 같은 failedRequestId로 공개. retryStopPersistence 대상 |
| 접수 뒤 처리 실패 | 프로세스가 살아 있는 동안 해당 티켓을 Failed 또는 유효한 Superseded로 종료. await를 영구 대기시키지 않음 |
| 수집 이벤트 큐 포화·닫힘·작업자 부재 | FAILED(CAPTURE_QUEUE_UNAVAILABLE). 새 blockId·수집 차단·구간 종료. IGNORED나 ACCEPTED로 바꾸지 않음 |

입력·큐 상태 같은 예상 가능한 실패를 호출 지점의 예외로 던지지 않는다. awaitResult는 같은 티켓에서 여러 번 기다려도 같은 최종 결과를 반환한다. 호출한 화면의 await 취소가 이미 접수한 명령을 취소하거나 티켓 결과를 바꾸지는 않는다.

로컬 DB 변경에는 하나의 논리 접수 순서와 유한 용량의 큐를 사용한다. 문맥 검증·큐 예약·sequence 배정·명령 등록·활성/삭제 보호 변경을 같은 짧은 접수 구역에서 결정한다. 소비자가 명령을 먼저 실행해도 관련 실행 중 상태가 아직 반영되지 않은 중간 상태를 보지 못하게 한다.

- 플랫폼 어댑터는 콜백을 하나의 전달 경로에서 동기 제출한다. 콜백마다 별도 코루틴을 시작해 순서를 먼저 뒤집은 뒤 큐에 넣지 않는다.
- 동시 호출 사이의 순서는 접수 구역이 정한 sequence다. 관측 시각·스레드 실행·DB 완료 시각으로 재정렬하지 않는다.
- 등록된 로컬 쓰기는 순서대로 처리한다. 최초 게시 → 제거 → 같은 키 재게시는 각각 원래 기록의 INSERT → 최초 제거 UPDATE → 새 기록 INSERT다.
- 삭제는 앞서 접수한 저장의 완료/취소 뒤 실행하는 장벽이다. 분석 계산은 큐를 점유하지 않고 결과 저장만 다시 접수한다.
- 일반 명령의 예약 실패는 최신 제어 요청도 바꾸지 않는다. 유효한 중지·로그아웃만 예약 실패와 관계없이 보호용 제어 순서를 먼저 갱신해 과거 시작 완료를 막는다.
- 인증 네트워크·긴 계산·DB 대기 중에는 접수 구역을 점유하지 않는다. 로그아웃의 인증 종료는 OFF 저장 큐 실패와 구분해 처리한다.

큐의 용량은 구현 설정에 명시하고 용량 1·닫힌 큐·작업자 중단을 재현해 검증한다. DROP_OLDEST·DROP_LATEST·CONFLATED로 원문·제거·삭제·제어 명령을 버리는 구성을 사용하지 않는다. trySend 같은 비대기 제출은 성공 여부를 반드시 검사한다. [Kotlin trySend 계약](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.channels/-send-channel/try-send.html)

작업자가 정상인 단순 포화에서는 이미 접수한 작업을 기존 순서로 처리한다. 작업자 종료 시 미완료 명령 티켓은 실패로 종료하고, 이미 ACCEPTED였던 미완료 수집 이벤트의 실패도 CollectionSnapshot의 저장 경로 오류로 공개한다. 이미 커밋한 데이터는 유지한다. 실패한 이벤트를 자동 재전송하거나 수집을 자동 재개하지 않는다.

오류 복구는 저장 가능 상태와 큐·작업자의 준비 상태를 함께 확인한다. 동일 blockId·최신 의사 ON·현재 수집 조건이 모두 유효해야 재개한다. 프로세스 종료로 사라진 큐·티켓은 복원하지 않으며 새 프로세스는 OFF로 준비한다.

## 4. 공통 데이터 모델

### 4.1 기록과 분석

| 모델 | 필드 |
| --- | --- |
| NotificationContent | packageName, appLabel?, title?, body?, firstObservedAt, lastContentUpdatedAt, contentVersion, isGroupSummary, isOngoing |
| AnalysisProgress | status, generation, errorCode? |
| AutomaticAnalysis | score, importance, contentVersion, generation, rulesRevision, algorithmVersion, appImportanceUsed, reasons |
| RemovalObservation | rawReason, observedAt, validClickElapsedMillis? |
| NotificationRecord | ref, content, progress, automaticAnalysis?, userImportance?, removal? |
| KeywordRule | ref, phrase, normalizedPhrase, direction, enabled |
| KeywordDraft | phrase, direction=INCREASE, enabled=true |
| KeywordPatch | 변경할 phrase?·direction?·enabled?. NULL은 해당 필드 변경 없음 |
| AppRule | packageName, label?, importance |
| RuleCatalog | keywords, appRules, rulesRevision |

규칙·분석 입력은 불변 복사본이다. Room Entity나 변경 가능한 라이브 목록을 전달하지 않는다.

- title·body의 NULL은 미제공이다. 제공된 공백·빈 텍스트를 분석 가능한 원문으로 만들지 않는다.
- automaticAnalysis는 현재 내용에 유효한 완료 결과만 제공한다. 대기·실패·제외에 0점 결과를 만들지 않는다.
- 사용자 판정이 있으면 최종 판정은 그 값이다. 없으면 유효 자동 판정, 둘 다 없으면 미분류다.
- RemovalObservation이 없으면 UNOBSERVED다. 사유로 CLICK·DISMISSED·OTHER를 계산한다.
- recordId·rawReason·버전·요청 ID로 원문을 유추하거나 로그를 만들지 않는다.

### 4.2 수집 상태

CollectionSnapshot은 다음 정보를 하나의 소유 컴포넌트가 일관되게 공개한다.

| 필드 | 의미 |
| --- | --- |
| context? | 현재 사용자 문맥. 인증 중에는 개인 설정 미표시 |
| initialization | PENDING · READY · FAILED |
| settings | 선택 앱·저장된 요청·controlRevision의 LoadState |
| permissionGranted | 현재 접근 권한 |
| listenerConnected | 실제 연결 상태 |
| effectiveDesired | 현재 실행의 가장 최근 시작·중지 의사 |
| storageBlock? | StorageBlock(blockId, error). 원문 저장·수집 큐 오류 차단 식별 |
| controlWriteError? | ControlWriteFailure(failedRequestId, kind, error). kind는 INITIALIZE·START·STOP |
| activeSessionId? | 현재 수집 구간 |
| primaryState | 화면 흐름 7.1절의 우선순위로 계산한 주 상태 |

DB의 collection_requested를 effectiveDesired로 매번 복사하지 않는다. 새 프로세스·새 인증 문맥의 준비는 [기능 명세 4.6절](./NotificationInsight-specification.md#46-프로세스-재시작과-자동-재개)의 공통 OFF 정책을 따른다. OFF 초기화 대기/실패는 시작을 차단하며 같은 문맥의 UI 재구독은 준비를 반복하지 않는다.

effectiveDesired가 OFF면 준비 조건이 같은 상황에서 중지가 저장 오류보다 우선한다. 미해결 오류는 보조 안내로 유지한다.

### 4.3 공통 문구 규칙

KeywordText는 phrase와 normalizedPhrase를 가진다. phrase는 입력의 앞뒤 공백만 제거한 표시 문구이며, normalizedPhrase는 그 문구의 영문 ASCII A~Z만 a~z로 바꾼 값이다. 내부 공백과 그 밖의 문자는 그대로 유지한다.

```kotlin
fun prepareKeywordText(input: String): KeywordText
fun matchesKeyword(
    title: String?,
    body: String?,
    normalizedPhrase: String
): Boolean
```

등록·수정·중복 검사는 같은 prepareKeywordText를 사용한다. 빈 phrase는 저장 시 INVALID_INPUT이다. 분석은 제목·본문 각각에 같은 영문 변환을 적용해 단순 포함 여부를 확인하며 두 필드를 이어 붙이지 않는다. 빈 normalizedPhrase는 일치로 처리하지 않는다. 언어 설정에 따른 변환·동의어·내부 공백 합치기를 하지 않는다.

예를 들어 앞뒤 공백을 제거한 Exam의 표시 문구는 Exam, 중복·일치 문구는 exam이다. 팀 프로젝트와 팀프로젝트는 다르다. %·_는 분석에서 문자 그대로 비교한다.

## 5. 인증과 사용자 문맥

### 5.1 공개 계약

```kotlin
interface SessionController {
    val state: StateFlow<SessionState>

    fun signIn(input: EmailPasswordInput): CommandTicket<UserContext>
    fun signUp(input: SignUpInput): CommandTicket<UserContext>
    fun retrySessionCheck(): CommandTicket<Unit>
    fun signOut(context: UserContext): CommandTicket<SignOutReceipt>
}
```

| 타입 | 의미 |
| --- | --- |
| SessionState | CHECKING · SIGNED_OUT · ACTIVE · SIGNING_OUT · UNAVAILABLE |
| ACTIVE의 데이터 | UserContext와 진입 이유: PROCESS_RESTORE · SIGN_IN · SIGN_UP · ACCOUNT_SWITCH |
| EmailPasswordInput | 단발 인증 입력. 로그·경로·공유 상태에 보존하지 않음 |
| SignUpInput | 이메일·비밀번호·확인값. 확인값은 입력 검증에만 사용 |
| SignOutReceipt | 인증 종료 완료와 중지 설정 저장 성공 여부·안전한 경고 코드 |

인증 SDK 어댑터는 상태 확인·가입·로그인·로그아웃만 담당한다. 로컬 DB 부모 행이 있다는 이유로 인증하지 않는다. 성공으로 반환한 UID와 실제 인증 상태의 UID가 일치해야 한다.

가입·로그인은 미로그인 상태에서 한 번에 하나만 접수한다. 활성 계정에서 다른 계정으로 바꾸려면 먼저 로그아웃한다. UI의 중복 제출 제한과 별개로 연결 계층에서도 진행 중 인증 명령을 중복 접수하지 않는다.

### 5.2 순서

1. 앱 연결 계층이 인증 상태를 한 번 구독한다.
2. UID가 확정되면 새 UserContext를 만들고 이전 개인 UI·구독을 정리한다.
3. CollectionController에 문맥을 연결한다. 현재 의사를 OFF로 둔 뒤 DB의 OFF 초기화를 요청한다.
4. 인증 성공과 수집 초기화 실패를 구분한다. DB 초기화가 실패해도 가입·인증 자체를 실패한 것으로 다시 제출하지 않는다.
5. 첫 로그인·가입은 수집 준비, 프로세스 인증 복원은 홈으로 연결한다.
6. 화면 진입은 contextId를 기준으로 한 내비게이션 담당 한 곳에서 처리한다. 인증 상태와 명령 결과 양쪽에서 중복 이동하지 않는다.

같은 UID의 단순 토큰 갱신·화면 재생성은 기존 contextId를 유지한다. 새 contextId가 발급된 경우에만 수집 문맥을 다시 준비한다.

### 5.3 로그아웃

signOut 접수 시 새 이벤트·개인 조작을 차단하고 현재 시작 의사를 OFF로 만든다. 그다음 중지 설정 저장과 인증 종료를 처리한다.

- 중지 저장이 실패해도 메모리 접수를 열지 않는다.
- 인증 종료에 성공했으면 개인 화면은 제거한다. SignOutReceipt에서 중지 설정 저장 실패를 별도로 구분하며 저장 성공으로 표시하지 않는다.
- 인증 상태가 불명확하면 CHECKING·UNAVAILABLE에서 재확인한다. 이전 ACTIVE 통지를 그대로 복원해 수집을 켜지 않는다.
- 로그아웃 의도가 대기 중이면 retrySessionCheck는 실제 상태를 확인하고 남은 로그아웃 처리를 이어간다. 같은 UID의 상태 통지만으로 ACTIVE 화면에 자동 복귀시키지 않는다.
- 새 프로세스·다음 로그인은 OFF 준비이므로 이전 DB의 ON으로 재개하지 않는다.
- 로그아웃 뒤 이전 UserContext의 설정 재시도 권한을 열지 않는다. 다음 같은 UID 로그인에서 OFF 초기화로 정리한다.

## 6. 수집 제어

```kotlin
interface CollectionController {
    val state: StateFlow<CollectionSnapshot>

    fun requestStart(context: UserContext): CommandTicket<CollectionSnapshot>
    fun requestStop(context: UserContext): CommandTicket<CollectionSnapshot>
    fun retryInitialization(context: UserContext): CommandTicket<CollectionSnapshot>
    fun retryStorage(
        context: UserContext,
        blockId: String
    ): CommandTicket<CollectionSnapshot>
    fun retryStopPersistence(
        context: UserContext,
        failedRequestId: String
    ): CommandTicket<CollectionSnapshot>
    fun refreshEnvironment(context: UserContext): CommandTicket<CollectionSnapshot>
    fun setSelectedApps(
        context: UserContext,
        packages: Set<String>
    ): CommandTicket<CollectionSnapshot>
}
```

인증 문맥 연결·해제는 앱 연결 계층 전용 동작이다. 각 화면에서 별도로 호출해 기동 초기화를 반복하지 않는다.

| 명령 | 접수·저장 계약 | 완료·실패 |
| --- | --- | --- |
| 문맥 준비 | 즉시 OFF·차단, 부모 준비와 DB OFF 초기화 | 성공해도 시작하지 않음. 실패는 시작 차단 |
| requestStart | 초기화·권한·앱·오류·최신 요청 확인 후 ON 저장 | 커밋·최신 문맥 확인 후 연결 대기 또는 수집 중 |
| requestStop | 즉시 접수 차단·OFF·구간 종료, 그다음 OFF 저장 | 저장 실패도 중지 유지. 최신 중지가 오래된 시작보다 우선 |
| retryInitialization | 현재 문맥의 FAILED 준비만 재시도 | READY면 현재 상태 반환·OFF 저장 없음, PENDING이면 BUSY. 실제 초기화 성공 뒤에도 사용자 시작 필요 |
| retryStorage | 현재 storageBlock의 blockId를 지정해 복구 | 접수·완료 모두 같은 블록일 때만 해제. 오래된 블록은 Superseded, 최신 의사가 ON일 때만 재개 |
| retryStopPersistence | 현재 STOP 저장 실패의 failedRequestId를 지정 | 해당 실패·현재 OFF 의사·제어 순서가 유효할 때만 OFF 재저장. 지난 실패는 Superseded |
| refreshEnvironment | OS 복귀 등에서 실제 접근 상태·현재 설정 재확인 | 권한 회수는 즉시 중단. 허용됐다는 이유만으로 시작·기동 초기화를 실행하지 않음 |
| setSelectedApps | 선택 저장, 마지막 해제 시 OFF를 같은 트랜잭션으로 처리 | 성공 뒤 해당 앱의 수집 허용·해제 적용. 실패는 저장 설정 유지 |

초기화 전에 요청한 시작은 NOT_INITIALIZED다. 직접 앱 설정·키워드 저장으로 수집 시작 의사를 바꾸지 않는다.

같은 contextId의 준비 연결은 멱등적이다. 완료된 준비를 다시 OFF 초기화하지 않는다. 화면 재구독·중복 재시도·늦은 초기화 결과도 현재 시작 의사를 끄지 못한다.

새 원문 저장 실패마다 새 blockId를 발급한다. 과거 블록의 복구 성공은 이후 발생한 블록을 해제하지 않는다. 새 시작·중지 등으로 과거 STOP 실패가 대체됐다면 그 실패 ID의 재시도는 현재 수집 상태를 바꾸지 않는다. 오류 식별자는 실행 중 상태이며 DB 테이블에 추가하지 않는다.

시작 요청 대기 중에는 접수를 열지 않는다. ON 저장과 최신 요청 확인이 완료된 뒤에만 수집을 허용한다. 중단·로그아웃은 기동 초기화나 다른 저장의 대기 중에도 즉시 접수를 차단한다. 마지막 앱 선택 해제는 중지와 같은 제어 효과를 가지며 오래된 시작 완료가 이를 되돌리지 못한다.

앱 선택 해제 시 그 앱의 활성 연결과 읽기 허가를 종료한다. 다른 앱의 구간은 유지한다. 같은 앱을 다시 선택해도 이전 허가를 재사용하지 않는다.

제어 성공은 현재 수집 상태를 알려 줄 뿐 직접 홈으로 이동하지 않는다. ViewModel·내비게이션 담당이 SetupOrigin에 따라 인증 직후/홈은 홈, 설정은 설정으로 복귀시킨다. Failed·Superseded는 성공 복귀를 일으키지 않는다.

## 7. 플랫폼과 수집 이벤트

### 7.1 플랫폼 포트

| 경계 | 입력·출력 |
| --- | --- |
| 알림 접근 | 현재 권한 확인·설정 화면 열기 결과 |
| 리스너 연결 | 실제 연결·단절 통지 |
| 앱 목록 | 노출 가능한 앱의 packageName·label·아이콘 참조 |
| 시계 | 관측 epoch 시각, 선택 기능의 단조 증가 시각 |

공통 모델에 Context·Intent·StatusBarNotification·FirebaseUser·Drawable·Room Entity를 넣지 않는다. 플랫폼 어댑터가 필요한 값만 변환한다. 권한 설정 화면을 열었다는 결과와 실제 허용 상태는 별개다.

플랫폼 조회·실행 포트의 형태는 다음과 같다. 이 읽기·설정 열기 동작은 DB 쓰기 티켓을 만들지 않는다.

```kotlin
interface NotificationAccessPort {
    fun readAccessState(): AccessSnapshot
    fun openAccessSettings(): CommandResult<Unit>
}

interface AppCatalogPort {
    suspend fun loadVisibleApps(): CommandResult<List<AppDescriptor>>
}
```

AccessSnapshot은 현재 permissionGranted를, AppDescriptor는 packageName·label·선택적인 아이콘 참조를 제공한다. 아이콘 참조에 실제 Drawable·Bitmap을 넣지 않는다. 리스너 연결 여부는 실제 연결 통지를 기준으로 유지한다. 설정에서 돌아오면 refreshEnvironment로 재확인하고, 앱 목록 미노출만으로 저장된 선택·중요도를 삭제하지 않는다.

### 7.2 이벤트 포트

```kotlin
interface NotificationCapturePort {
    fun tryAcquirePermit(packageName: String): CapturePermit?
    fun offerPosted(
        permit: CapturePermit,
        observation: PostedObservation
    ): CaptureReceipt
    fun offerRemoved(
        permit: CapturePermit,
        observation: RemovedObservation
    ): CaptureReceipt
    fun listenerConnectionChanged(connected: Boolean)
}
```

| 모델 | 필드·의미 |
| --- | --- |
| CapturePermit | 소유 문맥·수집 구간·패키지 허용 구간을 묶은 실행 중 허가 |
| PostedObservation | 시스템 키·패키지·표시명·제목/본문·유형·관측 시각 |
| RemovedObservation | 시스템 키·패키지·제거 사유·관측 시각 |
| 선택 시간 값 | 지원한 경우 같은 구간에서 측정한 단조 증가 시각 |
| CaptureReceipt | ACCEPTED(sequence) · IGNORED(reason) · SUPPRESSION_RELEASED · FAILED(error) |

허가를 먼저 얻은 뒤 제공된 텍스트를 복사한다. 허가가 없으면 원문을 읽어 저장·분석하지 않는다. 제출 시에도 문맥·구간·패키지 허용이 여전히 같은지 재확인한다.

CapturePermit은 원문 읽기 자격이며 DB 저장 접수 완료가 아니다. 중단·UID 변경·재연결·해당 앱 선택 해제/재선택으로 무효가 된 허가는 거부한다.

### 7.3 접수와 저장의 차이

- ACCEPTED는 같은 동기 접수 구역에서 큐 공간·sequence·원래 ownerUid/recordId·활성 연결 변경까지 확정됐다는 뜻이다. 저장 성공·건수 증가를 뜻하지 않는다.
- IGNORED는 중지·미선택·오래된 허가·억제된 게시·대상 연결 없음 등 정상 제외다.
- 접수된 이벤트는 당시 ownerUid·recordId·순서를 고정한다. 지연 작업에서 현재 UID나 새 활성 기록을 다시 붙이지 않는다.
- 저장 성공 후 조회 스트림이 바뀌면 UI 건수에 반영한다.
- 큐 예약 실패 시 해당 이벤트의 신규 활성 연결·제거 확정을 적용하지 않는다. FAILED를 반환하고 새 blockId로 오류를 공개해 새 접수를 차단·구간 종료한다. 기존 연결의 폐기는 오류에 따른 구간 종료이며 실패한 제거를 관측 완료로 기록하는 효과가 아니다.
- 접수 뒤 DB 실패·작업자 종료도 수집 오류로 공개한다. 이미 반환한 ACCEPTED를 저장 성공으로 취급하지 않는다. 상세 실패·순서 보장은 3.4절을 따른다.
- 원문을 포함한 이벤트를 오류·진단 로그에 출력하지 않는다.

### 7.4 제거와 삭제 억제

제거 처리의 순서는 고정한다.

1. 현재 수집 허가·UID·구간·패키지를 확인한다.
2. 활성 기록·DB 행 조회보다 먼저 현재 억제 키를 확인한다.
3. 일치하는 억제 항목이면 같은 동기 접수 구역에서 해당 키만 해제하고 SUPPRESSION_RELEASED를 반환한다. DB 명령이 없는 경로이므로 쓰기 큐 공간을 소비하지 않으며 뒤따르는 새 게시와 순서를 유지한다.
4. 이 경로에서는 삭제 기록·제거 사유·반응을 INSERT하지 않는다.
5. 억제가 없을 때 현재 활성 recordId에 최초 유효 제거를 등록한다.
6. 대응 기록이 없거나 이미 제거된 항목은 정상 무시한다.

억제 중 게시·갱신은 무시한다. 내용 변화·분석 완료·시간 경과로 해제하지 않는다. 실제 제거 후 새 게시가 오면 새 recordId를 생성한다. 이전 삭제 recordId에 대한 지연 작업 무효화는 유지한다.

현재 구간 종료로 메모리 상태를 폐기하는 것은 실제 제거 관측이 아니다. 같은 시스템 키의 이전 구간 이벤트로 새 구간 억제를 해제하지 않는다.

## 8. 기록과 규칙 Repository

### 8.1 기록

```kotlin
interface NotificationRepository {
    fun observeRecords(
        context: UserContext,
        query: RecordQuery
    ): Flow<LoadState<RecordListSnapshot>>

    fun observeRecord(
        context: UserContext,
        recordId: String
    ): Flow<LoadState<NotificationRecord?>>

    fun setUserImportance(
        context: UserContext,
        recordId: String,
        importance: UserImportance?
    ): CommandTicket<Unit>

    fun deleteRecord(
        context: UserContext,
        recordId: String
    ): CommandTicket<DeleteReceipt>

    fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt>
    fun retryAnalysis(
        context: UserContext,
        recordId: String
    ): CommandTicket<AnalysisAttemptRef>
}
```

- NULL 수동 판정은 자동 판정 사용이다. 자동 중요·미분류·분석 제외 중 어디로 돌아갈지는 실제 현재 데이터로 결정한다.
- 수동 판정은 해당 기록에만 적용하고 자동 결과·반응을 덮어쓰지 않는다.
- deleteRecord는 대상이 없으면 NOT_FOUND다. deleteAll의 정상 0건은 Applied다.
- DeleteReceipt는 삭제 건수를 제공한다. 설정·규칙은 삭제하지 않는다.
- 삭제 접수는 현재 연결·억제 처리와 DB 삭제 순서를 같은 조정 경로에서 보장한다.
- retryAnalysis의 Applied는 최신 스냅샷의 분석 시도가 준비·시작됐다는 뜻이다. 분석 성공·중요 판정을 뜻하지 않는다.
- 새 알림 INSERT·원문 갱신·제거 저장을 화면용 Repository의 공개 메서드로 제공하지 않는다.

### 8.2 규칙

```kotlin
interface RuleRepository {
    fun observeRules(context: UserContext): Flow<LoadState<RuleCatalog>>
    fun createKeyword(
        context: UserContext,
        draft: KeywordDraft
    ): CommandTicket<KeywordRule>
    fun updateKeyword(
        context: UserContext,
        keywordId: String,
        patch: KeywordPatch
    ): CommandTicket<KeywordRule>
    fun setKeywordEnabled(
        context: UserContext,
        keywordId: String,
        enabled: Boolean
    ): CommandTicket<KeywordRule>
    fun deleteKeyword(
        context: UserContext,
        keywordId: String
    ): CommandTicket<Unit>
    fun setAppImportance(
        context: UserContext,
        packageName: String,
        importance: AppImportance
    ): CommandTicket<AppRule>
}
```

키워드 정규화·중복은 저장 시에도 검증한다. 빈 patch는 변경 없음으로 처리하며 버전을 늘리지 않는다. 편집 대상이 사라졌으면 새로 등록하지 않는다.

patch는 사용자가 바꾼 필드만 포함한다. 오래된 전체 행으로 다른 필드의 최근 변경을 덮어쓰지 않는다. 중요도 초기화는 setAppImportance의 NORMAL이다. 수집 앱 선택은 CollectionController로만 변경한다.

규칙 변경과 rules_revision 갱신은 원자적이다. 과거 근거는 당시 값으로 유지하고 완료된 과거 기록을 자동 재분류하지 않는다.

## 9. 분석 경계

### 9.1 모델과 계산

| 모델 | 필드 |
| --- | --- |
| AnalysisAttemptRef | RecordRef, contentVersion, generation |
| AnalysisInput | attempt, 불변 NotificationContent, appImportance, 활성 키워드 복사본, rulesRevision, algorithmVersion |
| AnalysisOutput | score, autoImportance, reasons, algorithmVersion |
| AnalysisPreparation | READY(input) · SKIPPED(reason) · FAILED(error) |
| ApplyOutcome | APPLIED · IGNORED_STALE · IGNORED_MISSING |

```kotlin
interface ImportanceAnalyzer {
    fun analyze(input: AnalysisInput): AnalysisOutput
}
```

출력에는 소유자·recordId를 임의 지정하는 필드를 두지 않는다. AnalysisRunner가 원래 입력의 attempt로 반영한다.

동일 입력·버전은 동일 결과를 반환한다. 제목만 있는 알림을 점수 판정하며 내용 없음·양방향 충돌은 확인 필요다. 그룹 요약·지속 알림은 계산을 호출하기 전에 제외한다.

### 9.2 내부 저장 경계

| 내부 동작 | 입력 | 결과·조건 |
| --- | --- | --- |
| prepareAnalysis | RecordRef | 존재·UID·대상 확인, 같은 트랜잭션의 규칙/내용 읽기, RUNNING·generation 증가 후 READY |
| applyAnalysis | attempt, output | 존재·UID·contentVersion·generation·RUNNING 일치 시 분석 열만 갱신 |
| applyAnalysisFailure | attempt, 제어된 오류 코드 | 같은 조건에서만 FAILED. 오래된 실패는 새 성공을 덮어쓰지 않음 |
| recoverInterruptedAnalysis | 현재 UserContext | 새 작업 전 직렬화, 남은 RUNNING 무효화·실패 표시, 해당 UID만 처리 |

실제 DAO는 이 내부 경계를 구현한다. UI·분석기가 직접 호출하지 않는다.

스냅샷 확보 실패는 계산 실패와 구분한다. DB 쓰기가 가능할 때만 보호 조건으로 실패 상태를 저장하며, DB 자체 오류면 저장소 오류로 안내한다.

계산은 트랜잭션·UI 스레드 밖에서 수행한다. 결과가 0행에 반영되면 정상 폐기하고 INSERT하지 않는다. rulesRevision이 이후 바뀌었다는 이유만으로 시작 당시 스냅샷 결과를 거부하지 않는다.

## 10. 조회 조건과 요약

### 10.1 조회 모델

| 모델 | 필드·규칙 |
| --- | --- |
| RecordQuery | queryId, period, typeScope, packageName?, finalFilter, searchText |
| ResolvedScope | contextId, ownerUid, queryId, 상대 period, 기준 날짜·시간대·calendarRevision, 실제 기간 시작/끝, 유형·앱·판정·검색 조건 |
| RecordListSnapshot | scope, records, readAt |
| DeleteReceipt | deletedCount: Long |
| AppStat | packageName, label?, basicCount, importantCount |
| ValueCounts | T, X, N, I, G, R, U, A |
| ReactionCounts | C, D, O, M, observedClickPercent? |
| TimingSummary | validSampleCount, excludedCount, meanMillis? |
| StatisticsSnapshot | scope, valueCounts, appStats, reactionCounts, timing?, readAt |
| HomeSnapshot | contextId, queryId, todayScope: ResolvedScope, 오늘 요약, 전체 기간 A/R/T·키워드 수·최근 중요, readAt |

queryId는 호출 측이 새 조회·필터 변경·재시도 구독마다 발급한다. DB 키나 수집 명령 ID로 사용하지 않는다. Repository는 요청의 queryId를 해당 목록·요약 결과에 그대로 담는다.

기간과 검색 조건은 한 조회에서 해석해 고정한다. UNCLASSIFIED 필터는 BASIC 대상으로 정규화하며 타입 범위도 화면에 표시한다. 검색어의 와일드카드를 그대로 SQL 패턴으로 사용하지 않는다.

### 10.2 요약 Repository

```kotlin
interface SummaryRepository {
    fun observeHome(
        context: UserContext,
        queryId: String
    ): Flow<LoadState<HomeSnapshot>>

    fun observeStatistics(
        context: UserContext,
        period: StatisticsPeriod,
        queryId: String
    ): Flow<LoadState<StatisticsSnapshot>>
}
```

HomeSnapshot의 오늘·전체 기간 수치는 같은 DB 읽기 기준으로 묶는다. 통계의 가치·앱별·반응도 같은 스냅샷이다. 각 수치를 독립 Flow의 최근 값만으로 합치지 않는다.

- T=X+I+G+R+U, N=I+G+R+U, N=C+D+O+M을 유지한다.
- A는 전체 최종 중요이며 X의 수동 중요를 포함한다. I는 BASIC 중요다.
- 앱별 합계는 N, 앱별 중요 합계는 I다.
- 키워드 카드는 비활성 포함이다.
- 분포 N=0은 0%·대상 없음, 반응 비중 N=0은 NULL·관측 없음이다.
- timing은 선택 기능 미구현이면 NULL이다. 구현해도 표본 0이면 평균은 NULL이다.
- 날짜·시간대 변경은 10.3절의 CalendarRefreshSource에서 시작해 DB 변경과 별도로 재조회한다. 공개 queryId는 구독 동안 유지하고 호출 측이 새 구독을 시작할 때 교체한다.

수집 상태와 HomeSnapshot은 독립 영역으로 함께 표시할 수 있다. 이 경우에도 한 HomeSnapshot 내부 지표의 일관성은 유지한다.

### 10.3 날짜 변경과 재조회

| 모델·포트 | 계약 |
| --- | --- |
| CalendarContext | referenceDate: ISO 날짜, zoneId, calendarRevision. 한 번 확인한 기기 날짜·시간대 기준 |
| CalendarRefreshSource.observe() | `Flow<CalendarContext>`. 구독 시작 시 현재 기준을 즉시 공개하고 이후 변경을 전달 |
| CalendarRefreshSource.refreshNow() | 현재 날짜·시간대를 재확인하고 다음 날짜 경계 예약을 갱신하는 동기 요청. UI는 전경·대상 화면 복귀 및 지표 이동 전 호출 |

공통 달력 소스는 현재 구독이 있는 동안 현지 다음 날짜의 시작을 예약한다. 고정 24시간 간격으로 자정을 추정하지 않는다. 날짜·시각·시간대 변경 신호가 오면 현재 기준과 경계 예약을 다시 계산한다. 중복 신호를 합칠 수는 있지만 최신 기준 재확인을 생략하지 않는다.

달력 기준을 갱신할 때 calendarRevision을 현재 프로세스 안에서 단조 증가시킨다. 같은 기준의 중복 구독·화면 복귀는 현재 기준을 재확인해 사용할 수 있지만, 시각 변경 신호에서는 날짜가 같아도 다음 경계를 다시 예약한다. revision은 DB 키·관측 시각으로 사용하거나 새 프로세스로 복원하지 않는다.

Android 어댑터는 날짜·시각·시간대 변경 신호와 전경 복귀를 이 소스에 연결한다. 시스템 신호·타이머가 백그라운드에서 지연되더라도 구독 시작·전경/화면 복귀의 refreshNow로 최신 기준을 확인한다. 앱이 종료된 동안 자정 실행을 보장하는 별도 작업은 요구하지 않는다. [Android 날짜·시간 변경 신호](https://developer.android.com/reference/android/content/Intent#ACTION_DATE_CHANGED)

갱신 순서는 다음과 같다.

1. 달력 소스가 현재 기준·calendarRevision을 공개한다.
2. SummaryRepository와 기간을 사용하는 NotificationRepository가 내부 readGeneration을 증가시키고 이전 범위 DAO 구독·결과를 무효화한다. DB 변경이 없어도 실행한다.
3. 현재 상대 period와 새 CalendarContext로 실제 epoch 경계를 계산한다. TODAY·LAST_7_DAYS·LAST_30_DAYS는 매번 새 날짜 기준으로 해석한다.
4. 새 경계로 DAO를 다시 구독하고 단일 읽기 스냅샷을 만든다. HomeSnapshot은 todayScope와 오늘/전체 수치를 함께 반환한다.
5. 방출 직전에 현재 contextId·공개 queryId·calendarRevision·내부 readGeneration을 확인한다. 취소가 늦은 과거 조회의 성공·실패도 방출하지 않는다.

같은 구독 안의 날짜·DB 변경은 공개 queryId를 바꾸지 않는다. queryId는 구독 식별자이고 내부 readGeneration은 같은 구독 안의 새 읽기를 구분한다. 두 역할을 섞지 않는다. 전체 기간만 조회하는 목록은 날짜 경계로 시간 필터를 추가하지 않는다.

새 범위는 Loading부터 표시한다. 이전 결과를 보존하면 이전 todayScope/ResolvedScope와 readAt을 유지해 이전 기준임을 표시하며 새 날짜 결과로 오인시키지 않는다. 현재 지표의 목록 이동은 최신 달력 기준과 표시 scope가 일치하는 Content에서만 허용한다. 기준이 달라졌다면 먼저 갱신한다.

UI는 상대 기간·검색·필터를 복귀 문맥으로 보관한다. 복귀할 때 과거 epoch 경계를 고정 복원하지 않고 현재 달력 기준으로 조회한다. firstObservedAt 등 저장된 원본 시각은 수정하지 않는다.

날짜 소스·Repository·DAO 연결은 문서상 갱신 계약이며 Room의 테이블 변경 Flow만으로 자정 갱신이 보장된다고 간주하지 않는다. [Room 관측 조회](https://developer.android.com/training/data-storage/room/async-queries)

## 11. 내비게이션과 화면 콜백

| 문맥 | 보관할 값 | 계약 |
| --- | --- | --- |
| 상세 복귀 | ownerUid, 실제 진입 화면, 목록 조건·영역·위치, 상위 복귀 대상 | 홈 직접 진입과 목록 경유 구분 |
| 통계 경유 목록 | 기존 통계의 기간·위치 | 상세 → 목록 → 통계 순서 |
| 수집 준비 | ownerUid, SetupOrigin | AFTER_AUTH/HOME은 홈, SETTINGS는 설정 |
| 하위 앱 선택·OS 설정 | 기존 수집 준비 문맥 | 같은 준비로 돌아오고 원래 복귀 대상 유지 |

원문·토큰·비밀번호를 넣지 않는다. 같은 UID의 화면 복원이라도 과거 UserContext를 인증 증거로 재사용하지 않는다. 현재 문맥으로 조회를 다시 연결한다.

ViewModel의 사용자 동작은 다음 의미로 나눈다.

- 입력·필터·검색·탭 선택.
- 명령 제출과 현재 요청의 처리 결과 기다리기.
- 현재 contextId·queryId와 일치하는 상태만 화면에 반영.
- Applied일 때 해당 SetupOrigin·상세 복귀 문맥으로 이동.
- Failed일 때 같은 화면에서 오류 안내. 중지의 실제 효과는 수집 상태에서 확인.
- Superseded·지난 문맥 결과는 이동·실패 알림을 발생시키지 않음.

명령이 완료됐다고 수집기·Repository가 직접 화면을 이동하지 않는다.

오류 재시도 콜백은 현재 화면에 표시한 blockId 또는 failedRequestId를 전달한다. 버튼이 늦게 처리돼도 새 오류나 최신 시작·중지에 대한 다른 명령으로 해석하지 않는다.

상세처럼 queryId를 담지 않는 조회는 구독에 고정한 UserContext와 recordId를 현재 화면 대상과 비교한다. 규칙 조회는 고정한 UserContext를 확인한다. 취소된 과거 구독의 결과로 새 화면 상태를 쓰지 않는다.

## 12. 순서와 취소 계약

### 12.1 수명

| 대상 | 소유 수명 |
| --- | --- |
| 인증·수집 제어·쓰기 조정기 | 앱 프로세스 |
| 사용자 문맥 | 현재 인증 문맥 |
| 활성 키·억제·읽기 허가 | 현재 수집 구간·해당 앱 허용 구간 |
| 분석 계산 | 원래 attempt에 묶인 작업 |
| 화면 조회·편집 | 현재 ViewModel·화면 문맥 |

이미 접수한 명령은 UI의 await 취소만으로 되돌리지 않는다. CommandTicket은 내부 작업의 취소 핸들을 공개하지 않는다. 화면이 사라져도 필요한 중지 저장·삭제 보호를 먼저 해제하지 않는다.

취소 예외는 일반 오류로 바꾸지 않고 전파한다. Flow의 catch가 취소·하위 수집 오류까지 무조건 삼키도록 구현하지 않는다. [Kotlin Flow 예외 계약](https://kotlinlang.org/api/kotlinx.coroutines/kotlinx-coroutines-core/kotlinx.coroutines.flow/-flow/)

### 12.2 주요 흐름

| 흐름 | 순서 |
| --- | --- |
| 새 프로세스 | 즉시 OFF → 인증 확인 → 새 문맥 → DB OFF 초기화 → 사용자 시작 대기 |
| 시작 | 현재 요청 확인 → 초기화·권한·앱·저장 가능 확인 → ON 커밋 → 최신 문맥 확인 → 연결 대기/수집 |
| 중지 | 즉시 접수 차단·OFF → 구간 종료 → OFF 저장 → 결과 통지 |
| 원문 저장 실패 | 새 접수 차단 → 오류 게시 → 재시도 전 재개 금지 |
| 개별 삭제 | 현재 활성 ID 일치 시 키 억제 → 쓰기 순서의 DELETE → 지연 결과 거부 |
| 전체 삭제 | 해당 UID의 현재 키 억제·삭제 장벽 → 이전 저장 완료/취소 → DELETE → 새 키 수집 허용 |
| 실제 제거 | 현재 억제 검사·해제 또는 원래 recordId의 최초 제거 등록 |
| 분석 | 원자 스냅샷·generation 확보 → 순수 계산 → 버전·세대 조건부 반영 |

더 최신 중지·로그아웃은 과거 시작·복구 완료보다 우선한다. 같은 recordId 갱신·삭제·제거 명령은 접수 순서를 지킨다. 다른 기록의 긴 분석 계산이 쓰기 조정기를 점유하지 않게 한다.

## 13. 담당과 공유 경계

| 영역 | 주 담당 | 함께 확인할 내용 |
| --- | --- | --- |
| 공통 모델·경계 통합 | 양승훈 | 세 담당의 호출·결과 타입 일치 |
| SessionController·Firebase 어댑터 | 진승재 | UID·문맥·초기화·로그아웃 순서 |
| CollectionController·CapturePort·Room 저장 | 양승훈 | 즉시 차단·순서·억제 해제·안전한 쓰기 |
| RuleRepository | 진승재, Room 연결 양승훈 | 중복·부분 변경·rulesRevision |
| ImportanceAnalyzer | 김현우 | 불변 입력·결정적 점수·근거 |
| AnalysisRunner·조건부 저장 | 양승훈·김현우 | 스냅샷·내용 버전·generation |
| 보관함 ViewModel·수동 판정 | 진승재 | 현재 유효 결과·복귀 문맥 |
| Home·통계·SummaryRepository | 김현우, 집계 연결 양승훈 | A/I·기본 대상·반응 분모·스냅샷 |

공통 모델·인터페이스는 구현 패키지와 분리해 세 담당이 함께 참조한다. 공유 타입에 특정 화면·Room·Firebase 객체를 넣지 않는다. 기존 초안의 이름·코드는 이 계약과 맞는 부분만 검토해 사용한다.

UI·분석 개발용 샘플은 합성 데이터와 가짜 구현을 주입한다. 가짜 인증·샘플 저장소를 실제 개인 알림 수집이나 실사용 DB에 연결하지 않는다.

## 14. 인터페이스 완료 조건

아래는 후속 구현·계약 검증 기준이다. 실제 테스트 실행 결과가 아니다.

| 확인 ID | 시나리오 | 기대 결과 | 근거 |
| --- | --- | --- | --- |
| IFC-01 | 정상 수집 또는 중지 저장 실패·이전 DB ON·새 프로세스 | 조기 리스너 연결도 OFF, 초기화 전 시작 거절·명시적 시작 필요 | AC-19, FLOW-24, DB-18 |
| IFC-02 | 같은 인증 문맥의 UI 재생성·토큰 갱신 | contextId 유지, OFF 초기화·루트 이동 반복 없음 | FLOW-25 |
| IFC-03 | 중지 저장 실패·늦은 시작 완료 | 즉시 중지 유지, 실패 안내·OFF 저장만 재시도 | FLOW-20~22 |
| IFC-04 | OFF 초기화 대기·실패·재시도 성공 | 준비 전 시작 차단, 성공 뒤에도 사용자 시작 없이 수집하지 않음 | AC-19, FLOW-25, DB-19 |
| IFC-05 | 허가 후 UID·구간·앱 선택 변경 | 오래된 CapturePermit 제출 거부·다른 계정 귀속 없음 | AUTH-04~05, COL-03 |
| IFC-06 | 억제 중 게시·실제 제거·새 게시 | 제거 전에 무시, 행 조회 전 해제, 새 recordId | AC-20, DB-20~21 |
| IFC-07 | 중복 제거·같은 키의 새 기록 | 원래 recordId 최초 제거만 반영 | COL-07~08, DB-10 |
| IFC-08 | 기록 삭제와 지연 INSERT·분석 | 삭제 장벽 유지·결과 폐기·복원 없음 | DB-08~09 |
| IFC-09 | 재시도 중 이전 분석 성공·실패 도착 | 내용 버전·generation으로 오래된 결과 폐기 | DB-06 |
| IFC-10 | 규칙 저장·분석 진행 | 시작 스냅샷 근거 일치, rulesRevision 변경만으로 결과 거부 없음 | DB-07 |
| IFC-11 | 수동 판정·자동 결과 반영 동시 처리 | 사용자 판정 보존·원래 계정만 변경 | ANL-07~08, ARC-03 |
| IFC-12 | 정상 빈 결과·대상 없음·읽기 오류 | 빈 목록·NULL과 Error 구분 | STAT-08~09 |
| IFC-13 | 이전 UID·기간의 늦은 조회 | 현재 화면에 표시하지 않음 | FLOW-10, STAT-09 |
| IFC-14 | 홈·통계·연결 목록 | T/N/A/I·반응 불변식·범위 일치 | STAT-01~07, DB-12 |
| IFC-15 | 상세·수집 준비 진입 경로 | 저장 결과와 복귀 문맥 분리, 늦은 결과로 재이동 없음 | FLOW-16~19 |
| IFC-16 | UI 구독·await 취소 | 취소를 오류로 오인하지 않고 이미 접수한 보호 작업 유지 | DB-08, FLOW-21 |
| IFC-17 | 로그아웃 성공·중지 설정 저장 실패 | 인증 종료·개인 화면 제거, 저장 실패는 별도 경고, 자동 재개 없음 | AUTH-03, AC-19 |
| IFC-18 | 샘플 UI와 실제 수집 | 같은 계약을 사용하되 가짜 UID·합성 데이터 혼합 없음 | STAT-10 |
| IFC-19 | 준비 완료·시작 후 초기화 중복 호출 | READY는 현재 상태 반환, OFF 재저장·수집 중단 없음 | AC-19, FLOW-27, DB-19 |
| IFC-20 | 새 시작 뒤 과거 STOP 실패 재시도 | 실패 ID·현재 의사 검증 후 Superseded, 최신 시작 상태 유지 | FLOW-28, DB-23 |
| IFC-21 | 복구 중 새로운 저장 오류 발생 | 이전 blockId의 성공이 새 블록을 해제하지 않음 | FLOW-28, DB-22 |
| IFC-22 | 문구 정규화·중복·일치 | 표시 대소문자 보존, ASCII 영문 변환·내부 공백·리터럴 일치 기준 공유 | KEY-06~07, ANL-04 |
| IFC-23 | 명령 큐 포화·닫힘·작업자 부재·중복 await | 완료된 실패 티켓, 일반 명령 미접수 효과 없음, 중지의 즉시 차단 유지, 같은 티켓 최종 결과 동일 | AC-21, FLOW-29, DB-24 |
| IFC-24 | 동시 제출·게시→제거→재게시·삭제 장벽 | 동기 접수 sequence 순서·원래 ID 유지, 실패 예약의 유령 연결/억제 없음, 삭제 복원 없음 | AC-21, DB-24~25 |
| IFC-25 | 이벤트 큐 포화·접수 후 작업자 종료·복구 | FAILED/수집 오류 공개·차단, 미완료 티켓 방치 없음, 자동 재전송/재개 없음, 최신 blockId만 복구 | AC-21, FLOW-29, DB-25 |
| IFC-26 | DB 변경 없는 자정·시각/시간대 변경·전경 복귀 | 달력 소스→Repository→새 DAO 조회, 공개 queryId 유지·내부 세대 증가, 이전 결과 차단·현재 scope의 지표 이동만 허용 | AC-22, FLOW-30, DB-26 |

작업·담당·선행 조건은 구현 계획을 따른다. 이 문서는 연결 계약과 검증 기준을 정의한다.
