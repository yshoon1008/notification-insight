# NotificationInsight 공통 모델 및 연결 인터페이스 설계서

| 항목 | 내용 |
| --- | --- |
| 버전 | 1.1 |
| 작성일 | 2026-11-05 |
| 수정일 | 2026-11-21 |
| 기준 | [기능 명세서](./NotificationInsight-specification.md) · [화면 흐름](./NotificationInsight-screen-flow.md) · [DB 설계](./NotificationInsight-database-design.md) |
| 범위 | 모델·호출 경계·입출력·순서·오류·취소 계약 |
| 후속 작업 | 화면·작업 계획 연결·공통 타입 반영·담당별 구현·검증 |

코드는 인터페이스 형태를 설명하는 선언 예시다. 모델의 필드 의미는 이 문서, 저장 열·제약은 DB 설계, 화면 복귀는 화면 흐름 설계를 따른다. 개인 구현 진행과 실행 결과는 로컬 기록으로 관리한다.

## 1. 공통 기준

1. UI는 ViewModel의 상태와 콜백을 사용한다. Room·Firebase·알림 리스너를 직접 호출하지 않는다.
2. 모든 개인 데이터 요청은 인증으로 확인한 사용자 문맥에 묶는다.
3. 화면에 보이는 상태와 명령의 저장 결과를 구분한다.
4. 수집 중단은 명령 접수 시 즉시 적용한다. DB 저장 실패로 접수를 다시 열지 않는다.
5. 기동 중 접수는 차단하고 기존 UID의 저장 ON·유효 허용·현재 조건으로만 재개한다. 직접 인증과 영속 BLOCK은 OFF를 유지한다.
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

### 1.2 공개 계약과 통합 경계

공개 모델·메서드 이름은 [공통 계약](https://github.com/yshoon1008/notification-insight/blob/a17c25dbb2e5665781d10959e50ce655dd18ed57/app/src/main/java/com/team8/notificationinsight/core/contract/Repositories.kt)과 같은 커밋의 core/model을 기준으로 한다. 점수 설정은 ScoringSettingsRepository, 키워드·앱 중요도는 RuleRepository로 제공한다. Room 구현은 [설정 저장 경계](https://github.com/yshoon1008/notification-insight/blob/a17c25dbb2e5665781d10959e50ce655dd18ed57/app/src/main/java/com/team8/notificationinsight/data/settings/SettingsStores.kt)와 [키워드 저장 경계](https://github.com/yshoon1008/notification-insight/blob/a17c25dbb2e5665781d10959e50ce655dd18ed57/app/src/main/java/com/team8/notificationinsight/data/rules/KeywordStore.kt)를 구현한다.

다음은 실제 앱 연결 시 충족할 내부 계약이다. 공개 API 채택만으로 충족한 것으로 간주하지 않는다.

| 연결 범위 | 통합 계약 | 주 담당 |
| --- | --- | --- |
| 실제 저장소 주입 | RuleRepository·ScoringSettingsRepository의 공개 시그니처 유지, UID/contextId 검증·동기 접수·유한 큐 연결 | 양승훈 |
| Room 저장 경계 | UID별 조회·부분 변경·규칙 버전 원자 증가. 미저장과 읽기 실패 구분 | 양승훈 |
| 분석 실행·저장 | 원래 AnalysisInput을 결과 저장까지 보존하고 내부 applyAnalysis에 전달 | 양승훈 |
| 인증과 수집 | 인증 루트·로그아웃과 CollectionController의 즉시 OFF·저장 결과 연결 | 양승훈 |
| 처리 방식 조회 | 7.1.1절의 활성 확인과 10.1절의 조회 모델 확장을 호출부·합성 샘플과 함께 반영 | 양승훈 |

화면과 분석기는 공개 계약을 사용한다. 위 연결을 위해 UI 콜백이나 ImportanceAnalyzer의 입출력에 Room·수집 제어 타입을 추가하지 않는다. 이 문서의 처리 방식 모델과 내부 저장 경계는 통합 구현 계약이며, 선언 예시를 이미 연결된 동작으로 취급하지 않는다.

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
| DurationMillis | Long, 0 이상 | 유효 관측 경과 시간. 측정 불가는 해당 필드 NULL |
| MonotonicMillis | Long | 실행 중 elapsedRealtime 계열 시각. epoch·DB 키가 아니며 재시작 복원하지 않음 |
| ObservationRevision | Long, 0 이상 | 현재 프로세스의 활성 관측 변경 세대 |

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
| AnalysisExceptionReason | AD_LABEL · NO_USABLE_TEXT · CONFLICTING_KEYWORDS |
| ProcessingKind | CLICK_IMMEDIATE · CLICK_LATER · CLICK_TIME_UNKNOWN · DISMISS_IMMEDIATE · DISMISS_LATER · DISMISS_TIME_UNKNOWN · PENDING · LONG_REMAINING · OTHER_REMOVED · UNOBSERVED_UNKNOWN |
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

오류 복구는 저장 가능 상태와 큐·작업자의 준비 상태를 함께 확인한다. 동일 blockId·최신 의사 ON·현재 수집 조건이 모두 유효해야 재개한다. 프로세스 종료로 사라진 큐·티켓은 복원하지 않으며 새 프로세스는 기능 4.6절의 저장 의사·보호 기록·현재 조건을 새로 확인한다.

실제 RuleRepository·ScoringSettingsRepository의 쓰기 진입은 같은 접수기를 동기 호출한다. 저장소별 Mutex나 scope.launch의 실행 순서를 전체 접수 순서로 사용하지 않는다. 입력 검증·중복 검사·오류 매핑은 재사용하되 접수 이후의 DB 작업을 공통 조정기에 연결한다. 큐 안의 작업이 다시 같은 큐에 제출한 뒤 기다리는 중첩 구조를 만들지 않는다.

Repository는 접수 전에 현재 SessionController가 발급한 ownerUid/contextId와 사용자 공간 준비 상태를 검증한다. Store가 받는 ownerUid만으로 인증 문맥 검증을 대체하지 않는다. 읽기 구독 시작과 결과 공개에도 현재 문맥을 확인한다. 계정 전환 전에 이미 접수된 쓰기의 처리와 전환 후 새 요청의 거절은 2.1절의 계약을 따른다.

## 4. 공통 데이터 모델

### 4.1 기록과 분석

| 모델 | 필드 |
| --- | --- |
| NotificationContent | packageName, appLabel?, title?, body?, category?, firstObservedAt, lastContentUpdatedAt, contentVersion, isGroupSummary, isOngoing |
| AnalysisProgress | status, generation, errorCode? |
| AutomaticAnalysis | score?, importance, contentVersion, generation, rulesRevision, algorithmVersion, appImportanceUsed, reasons |
| RemovalObservation | rawReason, observedAt, elapsedMillis? |
| NotificationRecord | ref, content, progress, automaticAnalysis?, userImportance?, removal? |
| KeywordRule | ref, phrase, normalizedPhrase, direction, enabled |
| KeywordDraft | phrase, direction=INCREASE, enabled=true |
| KeywordPatch | 변경할 phrase?·direction?·enabled?. NULL은 해당 필드 변경 없음 |
| AppRule | packageName, label?, importance |
| ScoringSettings | keywordPoints(0~50), appPoints(0~50), categoryPoints(0~20). 각 값은 5의 배수. DEFAULT는 40/20/5 |
| RuleCatalog | keywords, appRules, rulesRevision. 화면용 규칙 목록 |

규칙·분석 입력은 불변 복사본이다. Room Entity나 변경 가능한 라이브 목록을 전달하지 않는다.

- title·body의 NULL은 미제공이다. 제공된 공백·빈 텍스트를 분석 가능한 원문으로 만들지 않는다.
- automaticAnalysis는 현재 내용·generation에 유효한 완료 결과만 제공한다. 대기·실패·제외에 0점 결과를 만들지 않는다.
- AnalysisReasons는 하나의 formatVersion=2 형식이다. exceptionReasons에 AD_LABEL이 있으면 score=NULL·importance=NORMAL인 광고 일반 확정이다. 나머지는 score 0~100의 계산 결과다. 광고에 임의의 0점이나 참고 점수 계산을 추가하지 않는다.
- appImportanceUsed는 원래 AnalysisInput.appImportance를 보존하는 필수 스냅샷이다. 광고에도 보존하지만 점수 계산에 적용했다는 뜻으로 표시하지 않는다. 광고의 근거 표시·검증은 9.1절을 따른다.
- category는 발신 앱의 원값이며 미제공은 NULL이다. 알 수 없는 분류는 기여 0으로 계산한다. category만 변경돼도 내용 버전을 증가시킨다.
- 처리 방식은 10.1절의 통합 확장 조회 결과이며 저장 열이 아니다. 10.4절의 같은 조회 시각·현재 관측 기준으로 생성하고 분석 입력에는 사용하지 않는다.
- 사용자 판정이 있으면 최종 판정은 그 값이다. 없으면 유효 자동 판정, 둘 다 없으면 미분류다.
- RemovalObservation이 없으면 UNOBSERVED다. 사유로 CLICK·DISMISSED·OTHER를 계산한다. 클릭/삭제를 포함한 최초 유효 제거의 elapsedMillis를 removal_elapsed_ms에 저장하며 NULL은 시간 모름이다. 시간 측정과 처리 방식 분류는 필수, 평균 표시는 선택이다.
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
| environmentError? | 권한·현재 설정 재조회 오류. 이전 권한 값은 마지막 관측값이며 이 오류가 있으면 수집 허가로 쓰지 않음 |
| primaryState | 화면 흐름 7.1절의 우선순위로 계산한 주 상태 |

DB의 collection_requested를 effectiveDesired로 매번 복사하지 않는다. [기능 명세 4.6절](./NotificationInsight-specification.md#46-프로세스-재시작과-자동-재개)에 따라 PROCESS_RESTORE의 후보만 UID·보호 기록·현재 조건으로 검증하고 직접 인증은 OFF로 준비한다. 준비 대기/오류는 접수를 차단하며 같은 문맥의 UI 재구독은 준비를 반복하지 않는다.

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
3. 앱 연결 계층은 UserContext와 SessionEntryReason을 함께 수집 소유자에 전달한다. 준비 중 접수를 차단하고 PROCESS_RESTORE와 직접 인증의 저장/보호 기록 준비를 구분한다.
4. 인증 성공과 수집 초기화 실패를 구분한다. DB 초기화가 실패해도 가입·인증 자체를 실패한 것으로 다시 제출하지 않는다.
5. 첫 로그인·가입은 수집 준비, 프로세스 인증 복원은 홈으로 연결한다.
6. 화면 진입은 contextId를 기준으로 한 내비게이션 담당 한 곳에서 처리한다. 인증 상태와 명령 결과 양쪽에서 중복 이동하지 않는다.

PROCESS_RESTORE는 새 프로세스에서 기존 인증 세션을 복원하는 진입에 한정한다. 직접 인증 결과·진행 중 로그아웃/계정 전환의 재확인을 복원 사유로 바꾸지 않는다. 같은 UID의 단순 토큰 갱신·화면 재생성은 기존 contextId를 유지한다. 새 contextId가 발급된 경우에만 수집 문맥을 다시 준비한다.

### 5.2.1 앱 수명 범위의 수집 구성

AuthenticatedCollectionRoot는 실제 SessionController·앱 소유 CoroutineScope·공유 Room DB·등록된 리스너 ComponentName을 받아 한 번 생성한다. create는 실제 applicationContext.packageName, AndroidNotificationAccessPort, Room 준비/제어/이벤트 Store를 같은 CollectionCoordinator·SerialCommandQueue에 연결한다. AppContainer.collectionController는 이 루트의 collection과 같은 인스턴스이며 다른 로컬 쓰기도 이 루트의 commands를 재사용한다. 화면마다 생성하거나 샘플 SessionController를 실제 서비스에 주입하지 않는다. 인증 구현·Firebase 설정·서비스 등록은 호출 측에서 제공하며 루트가 임의 UID로 대체하지 않는다.

루트는 인증 상태를 한 번 구독한다. 최신 ACTIVE 문맥이 바뀌면 이전 문맥을 해제하고 entryReason을 고정해 새 문맥을 준비한다. 기동 경로에서 설정·보호 기록과 최초 환경 조회를 한 번 확인한 뒤 복원 여부를 결정하며, 준비·환경 조회 오류를 자동 반복하거나 인증 실패로 바꾸지 않는다. Application과 실제 리스너의 서비스 기동에서도 화면 없이 같은 런타임을 한 번 생성한다. 같은 문맥의 상태 갱신은 수집 준비·환경 조회·현재 의사를 초기화하지 않는다. CHECKING·SIGNED_OUT·SIGNING_OUT·UNAVAILABLE에서는 문맥을 해제한다. 포트의 문맥 검사도 구독자가 받은 과거 ACTIVE 값 대신 현재 SessionController.state.value를 직접 읽으므로 루트 관측이 늦어도 현재 비활성 인증 상태에서 새 읽기 허가·이벤트 접수를 허용하지 않는다.

이 구독은 로그아웃 명령을 구현하거나 OFF 저장 성공을 보장하지 않는다. 인증 소유자는 5.3절의 즉시 중지·원래 UID의 OFF 저장·인증 종료·SignOutReceipt를 같은 앱 쓰기 경계에서 조정해야 한다. StateFlow의 중간 상태가 모두 전달된다고 가정해 중지를 대신하지 않는다. 인증 불확실성 뒤 복원도 중지/문맥 해제를 보장한 뒤 수행하고, 로그아웃·재로그인에는 새 contextId를 발급한다. 루트의 detach나 close를 stopPersisted=true의 근거로 사용하지 않는다.

루트와 서비스는 같은 ListenerConnectionState.process를 기본으로 사용한다. 테스트에서 주입하는 별도 소스도 양쪽에 동일하게 제공한다. 루트 close 또는 부모 범위 종료는 먼저 새 접수를 차단하고 자기 바인딩·문맥·큐·자식 범위만 해제한다. OS 연결 사실을 false로 조작하거나 호출 측의 DB·부모 범위를 종료하지 않는다. 화면 재생성·탭 이동은 close 사유가 아니다. 앱 루트 교체 시 이전 루트를 해제하고, SDK 객체·UI Context·인증 입력을 수집 상태에 보관하지 않는다.

### 5.3 로그아웃

signOut 접수 시 새 이벤트·개인 조작을 차단하고 현재 시작 의사를 OFF로 만든다. 그다음 중지 설정 저장과 인증 종료를 처리한다.

Application의 CollectionAppRuntime은 실제 FirebaseSessionController와 AuthenticatedCollectionRoot를 프로세스당 한 번 구성한다. 인증 소유자는 SIGNING_OUT을 먼저 공개해 읽기/명령 문맥을 차단하고 루트의 내부 stopForSignOut(context)을 호출한다. 이 경계는 일치하는 현재 수집 문맥을 즉시 해제하고 원래 UID의 재개 BLOCK을 요청한 뒤 OFF 트랜잭션을 같은 큐에 예약한다. 인증이 비활성이 된 뒤에도 이 로그아웃 저장은 원래 UID로 완료할 수 있으며 다른 계정의 설정을 갱신하지 않는다. 예약/저장 실패를 true로 반환하지 않는다. Firebase 인증 종료는 해당 결과를 기다린 뒤 수행하고 stopPersisted·warningCode를 실제 결과로 채운다. 일반 UI의 과거 문맥 재시도 권한으로 이 내부 경계를 공개하지 않는다.

로그인/가입은 한 번에 하나만 접수하고 결과 UID가 현재 Firebase UID와 일치할 때만 ACTIVE를 공개한다. 로그아웃 도중 다른 UID가 확인되면 새 계정을 종료하지 않는다. 인증 종료가 불확실하면 로그아웃 의도를 유지하고 retrySessionCheck로 마무리한다. 실제 Firebase 설정 없이 합성 UID를 발급하지 않는다.

- 중지 저장이 실패해도 메모리 접수를 열지 않는다.
- 인증 종료에 성공했으면 개인 화면은 제거한다. SignOutReceipt에서 중지 설정 저장 실패를 별도로 구분하며 저장 성공으로 표시하지 않는다.
- 인증 상태가 불명확하면 CHECKING·UNAVAILABLE에서 재확인한다. 이전 ACTIVE 통지를 그대로 복원해 수집을 켜지 않는다.
- 로그아웃 의도가 대기 중이면 retrySessionCheck는 실제 상태를 확인하고 남은 로그아웃 처리를 이어간다. 같은 UID의 상태 통지만으로 ACTIVE 화면에 자동 복귀시키지 않는다.
- 로그아웃 UID는 BLOCK 또는 DB OFF 확정으로 다음 기동 재개를 차단하고, 다음 직접 로그인도 OFF로 준비한다. 두 저장 미확정의 한계/경고는 기능 4.6절을 따른다.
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

앱 루트의 준비 연결은 다음 내부 경계를 사용한다. 인증 계층이 발급한 현재 UserContext를 읽는 함수를 주입하고 호출 시와 저장 완료 시 모두 문맥을 확인한다. CollectionController의 공개 명령 시그니처는 유지한다.

```kotlin
// CollectionCoordinator: 앱 범위 런타임 소유자
val state: StateFlow<CollectionSnapshot>
fun attachContext(context: UserContext, entryReason: SessionEntryReason): CommandTicket<CollectionSnapshot>
fun detachContext(context: UserContext): CommandTicket<CollectionSnapshot>
fun retryInitialization(context: UserContext): CommandTicket<CollectionSnapshot>
fun requestStart(context: UserContext): CommandTicket<CollectionSnapshot>
fun requestStop(context: UserContext): CommandTicket<CollectionSnapshot>
fun retryStopPersistence(context: UserContext, failedRequestId: String): CommandTicket<CollectionSnapshot>
fun setSelectedApps(context: UserContext, packages: Set<String>): CommandTicket<CollectionSnapshot>
fun refreshEnvironment(context: UserContext): CommandTicket<CollectionSnapshot>
fun listenerConnectionChanged(connected: Boolean)
fun reportStorageFailure(context: UserContext, error: AppError): CommandResult<StorageBlock>
fun retryStorage(context: UserContext, blockId: String): CommandTicket<CollectionSnapshot>
fun tryAcquirePermit(packageName: String): CapturePermit?
fun validateCapturePermit(permit: CapturePermit, packageName: String): CaptureIgnoreReason?
fun offerPosted(permit: CapturePermit, observation: PostedObservation): CaptureReceipt
fun offerRemoved(permit: CapturePermit, observation: RemovedObservation): CaptureReceipt
fun deleteRecord(context: UserContext, recordId: String): CommandTicket<DeleteReceipt>
fun deleteAll(context: UserContext): CommandTicket<DeleteReceipt>
fun environmentChanged(
    context: UserContext,
    permissionGranted: Boolean,
    listenerConnected: Boolean
): CommandTicket<CollectionSnapshot>
```

attachContext는 새 문맥을 접수 차단·PENDING으로 전환하고 entryReason을 준비 시도에 고정한다. PROCESS_RESTORE는 기존 UID의 설정을 보존해 읽고, 그 외 직접 인증은 부모 준비·OFF 저장·BLOCK을 처리한다. 같은 문맥 READY는 현재 snapshot, PENDING은 BUSY, FAILED는 명시적 retryInitialization으로 원래 진입 이유를 유지한다. detachContext와 문맥 전환은 대기 중 복원 후보를 무효화한다.

인증 진입 이유는 CollectionCoordinator의 준비 시도에 고정한다. CollectionPreparationStore는 기존 initializeOff(ownerUid)를 유지하고 readForRestore(ownerUid)를 추가하며 Coordinator가 진입 이유에 맞는 연산을 선택한다. 직접 인증의 OFF 경로는 기존 PreferencesDao.initializeCollectionOff를, 기존 UID 복원은 ensureUser/readSnapshot과 ResumeGuardStore를 사용한다. 보호 기록·권한/선택·쓰기 준비와 현재 인증 문맥/최신 요청 검사가 끝나기 전 effectiveDesired를 켜지 않는다. 저장값 손상은 DATA_INVALID, 준비 실패는 INITIALIZATION_FAILED, 환경 조회 실패는 별도 환경 오류로 공개하며 취소는 전파한다. 공개 CollectionController의 UI 명령 시그니처는 유지한다.

ResumeGuardStore는 DB 설계 8.4절의 UID별 허용/차단·controlRevision 검증을 담당한다. ON 커밋 성공만으로 접수를 열지 않으며 최신 허용 기록 확정까지 필요하다. 중지 접수는 메모리 차단을 파일 I/O보다 먼저 적용하고 BLOCK 요청을 원문 큐 예약 실패와 독립적으로 남긴다. 짧은 admissionLock에서 I/O를 기다리지 않으며, 각 완료는 UID·요청 세대·제어 버전을 확인해 늦은 ALLOW가 최신 중지/오류를 되돌리지 못하게 한다. BLOCK/DB OFF 중 하나가 확정되면 다음 기동 재개를 차단하고, 둘 다 미확정이면 현재 OFF와 다음 기동 중지 미보장 경고를 구분한다.

준비와 후속 로컬 쓰기는 앱 범위에서 주입하는 같은 SerialCommandQueue를 사용한다. 큐는 유한 용량이며 일반 접수 실패는 완료된 실패 티켓으로 반환한다. 문맥 준비의 전체 PENDING/OFF 상태를 먼저 등록하고 저장 작업을 접수하므로 소비자가 미완성 준비 상태를 보지 않는다. 문맥 전환은 이전 준비 티켓을 Superseded로 종료하고, 이미 실행 중인 쓰기는 원래 UID로만 완료하거나 취소한다. 큐가 닫히거나 작업자가 종료하면 실행/대기 티켓을 미완료로 남기지 않는다. 큐 종료·취소를 저장 롤백의 증거로 사용하지 않는다. 화면은 공유 큐를 종료하지 않는다.

준비 상태 변경과 큐 접수는 같은 admissionLock의 짧은 동기 구역에서 처리한다. 해당 구역과 실패 콜백 안에서 DB 작업·SDK 호출·비동기 완료 대기를 수행하지 않는다. 현재 인증 문맥 조회 함수도 인증 소유자의 현재 상태를 읽는 용도로 한정한다.

environmentChanged는 앱 루트·플랫폼 소유자가 확인한 현재 권한·연결 사실을 동기 전달하는 내부 경계다. 설정 화면 진입·복귀 자체를 허용으로 추정하지 않는다. 확인된 새 사실은 대기 중 과거 조회를 Superseded로 끝낸다. 권한 회수는 같은 접수 구역에서 최신 중지·OFF를 먼저 적용하고 OFF 저장을 요청한다. 권한 허용·연결 사실만으로 OFF를 켜지 않는다. 현재 의사가 ON인 경우에도 7.2.1절의 모든 구간 조건을 만족해야 activeSessionId를 발급한다.

refreshEnvironment는 앱 범위 CoroutineScope와 NotificationAccessPort를 주입받는다. SDK 조회는 공유 접수 잠금·DB 큐 밖에서 수행해 중지/OFF 저장을 지연시키지 않는다. 현재 문맥·READY를 확인하고 중복 조회·조회 중 새 시작은 BUSY다. 권한 회수가 확인되면 현재 OFF를 즉시 적용하고 같은 조회 티켓으로 OFF 저장을 접수한다. 실패는 그 티켓 ID의 STOP ControlWriteFailure이며 큐 포화도 OFF를 되돌리지 못한다. 허용이면 같은 FIFO에서 현재 UID 설정을 읽어 공개하며, DB의 ON을 현재 의사로 복사하지 않는다. 단순 조회 큐 예약 실패는 기존 현재 의사를 바꾸지 않는다. 조회는 기동 초기화·자동 시작을 수행하지 않는다.

권한 SDK/접수된 설정 조회 실패는 environmentError로 구분하고 ENVIRONMENT_UNAVAILABLE로 표시한다. 권한 거부·선택 앱 없음으로 대체하지 않으며 저장 목록·현재 의사는 보존하고 현재 구간을 종료한다. 오류가 있으면 새 시작·이벤트 읽기/접수를 차단한다. 성공한 명시적 재조회는 최신 문맥일 때만 오류를 해제한다. 기존 의사가 ON인 일시 조회 실패와 실제 회수로 OFF가 된 경우를 구분하며, 재허용은 OFF를 켜지 않는다. 원문 저장 오류 storageBlock·최신 STOP 저장 실패는 재조회 성공만으로 해제하지 않는다. 문맥 해제·전환·새 사실 뒤 과거 결과는 상태를 바꾸지 않는다. await 취소는 앱 소유 작업을 취소하지 않으며 앱 소유 범위 종료도 티켓을 대기 상태로 남기지 않는다.

AndroidNotificationAccessPort는 실제 서비스 ComponentName을 앱 루트에서 받으며 컴포넌트 단위로 접근을 조회한다. 개발용 probe도 같은 어댑터를 사용한다. ListenerConnectionState는 프로세스의 실제 콜백 사실을 보관하고, 인증된 앱 루트가 공유 접수 잠금 밖에서 bindCapture(coordinator)로 같은 수집 소유자의 연결 통지와 이벤트 포트를 함께 연결한다. 연결 사실만 전달할 때는 bind(coordinator::listenerConnectionChanged)를 사용한다. 동기 sink는 짧고 재진입·DB/SDK 호출을 하지 않는다. 화면 표시용 StateFlow와 달리 sink는 빠른 단절/재연결도 순서대로 전달한다. 서비스 인스턴스별 불투명 owner로 이전 서비스의 늦은 종료를 무시한다. 새 바인딩 뒤 과거 바인딩의 close는 새 소유자를 해제하지 않는다. 화면은 이 바인딩이나 프로세스 연결 사실을 초기화하지 않는다. 바인딩 해제는 OS 단절이나 수집 중지 명령을 대신하지 않으며, 인증 루트가 문맥 해제·중지를 별도로 수행한다.

listenerConnectionChanged는 권한을 바꾸지 않는다. 단절은 현재 구간을 종료하되 현재 시작 의사는 유지하며, 연결은 사실만 공개한다. 원문 읽기 허가·활성 구간의 발급은 수집 소유자의 별도 조건 확인을 따른다. 새 프로세스의 연결 사실 기본값은 false이며, 현재 프로세스에서 이미 확인된 연결은 직접 인증의 OFF 준비나 기존 UID의 복원 검증 중에도 연결 사실로 유지한다. 이를 수집 허가로 사용하지 않는다.

CollectionControlStore는 같은 큐의 소비자에게 readSettings와 writeRequested(ownerUid, expectedRevision, requested)를 제공한다. RoomCollectionControlStore는 PreferencesDao의 UID 조회·조건부 부분 갱신을 사용하고 Saved/Conflict를 구분한다. 변경 직전에 현재 설정을 조회하고 control_revision 충돌이면 아직 최신인 요청만 한 차례 재조회·재시도한다. 연속 충돌은 해당 START_PERSIST_FAILED/STOP_PERSIST_FAILED로 종료하며 자동 무한 재시도하지 않는다. 손상·부모 누락은 기본 설정으로 바꾸지 않고 DATA_INVALID로 공개한다. 취소는 전파하고 트랜잭션 밖에서 오류를 변환한다.

시작 저장 중 같은 시작은 BUSY다. 새 중지는 준비·시작 저장 중에도 즉시 적용하며 기존 요청은 Superseded로 종료한다. 일반 시작과 중지 저장 재시도는 큐 예약 실패 시 기존 제어 요청·상태·오류 ID를 유지한다. 중지 재시도를 접수하면 그 요청이 최신 중지 저장 시도가 된다. 재시도도 실패한 경우 새 티켓 ID가 현재 실패 ID가 되며, 성공하면 오류를 해제한다. 이전 실패 ID의 재시도는 현재 제어를 바꾸지 않는다. 준비 완료가 뒤늦게 도착해도 그동안 발생한 STOP 저장 실패를 지우지 않는다.

setSelectedApps는 READY의 현재 문맥에서 입력을 복사해 접수하며, 빈 패키지와 본 앱 패키지는 INVALID_INPUT이다. 본 앱 식별자는 앱 루트가 실제 applicationContext.packageName으로 주입한다. 노출 가능한 앱 목록과 대조해 저장된 미노출 선택을 지우지 않는다. 선택 저장 중 같은 선택 저장과 새 시작은 BUSY이며 중지는 즉시 가능하다.

선택 저장도 일반 명령이므로 큐 예약 실패 시 기존 선택·현재 의사·최신 제어 요청·오류를 바꾸지 않는다. 빈 선택의 예약 성공 시에는 반환 전에 최신 중지 의사·OFF·구간 종료를 적용하고 이전 시작 완료를 무효화한다. 선택 플래그 해제와 DB OFF는 PreferencesDao.setSelectedPackages의 같은 트랜잭션으로 저장한다. 부분 변경은 성공 전 선택을 유지하고 성공 뒤 다른 선택 앱의 현재 시작 의사를 보존한다. 재선택은 현재 OFF를 자동으로 켜지 않는다.

CollectionControlStore.writeSelected(ownerUid, expectedRevision, packages)는 Saved/Conflict를 반환한다. 선택 저장은 최신 선택 요청에 대해 한 차례 충돌 재조회·재시도하며, 일반 저장 실패는 WRITE_FAILED·손상은 DATA_INVALID다. 실패하면 저장된 선택을 유지한다. 빈 선택이 이미 접수됐다면 저장 실패에도 현재 OFF는 유지하고, 아직 최신 중지 의사일 때만 같은 선택 티켓 ID의 STOP ControlWriteFailure를 공개한다. retryStopPersistence는 OFF만 재저장하며 실패했던 선택 변경을 다시 적용하지 않는다. 선택 초안 재저장은 setSelectedApps로 명시적으로 요청한다.

제어 의사의 순서와 선택 저장의 완료는 분리한다. 더 최신 중지는 과거 ON 완료를 차단하지만, 이미 접수한 선택 저장을 폐기하지 않는다. 해당 선택은 원래 UID에 저장한 뒤 현재 문맥일 때만 설정을 공개한다. 오래된 선택 성공·실패는 최신 제어 의사·오류 ID를 덮어쓰지 않는다. 문맥 전환·해제는 이전 선택 티켓을 Superseded로 종료한다. 실제 앱별 활성 연결·읽기 허가의 종료는 7절의 수집 소유자가 같은 접수 경계에서 처리한다.

앱 루트는 같은 Coordinator를 CollectionController로 주입한다. reportStorageFailure는 수집 쓰기 소유자만 호출하는 내부 경계로, 현재 인증 문맥·READY를 확인한 뒤 새 blockId를 발급하고 현재 구간을 종료한다. 현재 시작 의사는 유지한다. 사용자 중지 뒤 늦은 저장 실패도 새 블록은 보조 오류로 남기며 OFF를 켜지 않는다. 이벤트 원문·DB 예외 메시지를 이 경계에 전달하거나 기록하지 않는다. 새 오류는 진행 중 이전 복구 티켓을 Superseded로 끝낸다.

retryStorage는 현재 blockId만 받는다. 과거/없는 블록은 Superseded, 같은 블록의 중복 복구는 BUSY이며 retryable=false 오류는 변경 없이 Failed다. 같은 FIFO 예약 실패는 블록·현재 의사를 바꾸지 않는다. 접수 후에는 CollectionControlStore.verifyStorage(ownerUid)로 실제 쓰기 커밋을 확인한다. Room 어댑터는 PreferencesDao.verifyCollectionStorage의 트랜잭션 바깥에서 오류를 변환한다. 검증은 기존 사용자 행에 동일한 collection_requested/control_revision을 조건부 UPDATE하고 영향 행 1개를 확인한다. 새 사용자·설정·기록을 만들거나 선택·규칙·버전을 바꾸지 않는다. 조회만 성공한 것을 쓰기 복구로 취급하지 않는다.

복구 결과 공개 때 현재 문맥·같은 blockId·큐/작업자 준비를 다시 확인한다. 실패는 같은 블록 ID에 안전한 오류를 유지하며 실패한 알림을 재전송하지 않는다. 성공은 그 storageBlock만 해제한다. 기존 OFF를 켜거나 environmentError·STOP ControlWriteFailure를 지우지 않는다. 현재 의사 ON·확인된 권한·선택 앱·연결·환경/저장 오류 없음 조건을 모두 만족하면 같은 소유자의 상태 게시에서 새 구간을 연다. 복구는 저장 경로 확인 명령이며 권한 SDK를 중복 조회하지 않는다. OS 복귀·권한 재확인은 refreshEnvironment로 별도 수행한다.

미해결 블록이 있는 새 시작은 당시 blockId를 고정하고 같은 큐에서 쓰기 확인을 먼저 수행한다. 확인 전후 최신 제어 요청·블록을 검증하고, ON 저장 성공 후에도 같은 블록·최신 요청·큐/작업자가 유효하고 같은 버전 ALLOW가 확정돼야 해당 블록을 해제한다. 중지·새 오류·저장 실패가 앞선 확인으로 현재 의사나 오류를 되돌리지 못하게 한다. 재시도 불가능한 블록은 자동 복구·초기화·데이터 삭제로 우회하지 않는다.

| 명령 | 접수·저장 계약 | 완료·실패 |
| --- | --- | --- |
| 문맥 준비 | 즉시 접수 차단, entryReason별 설정·재개 보호·환경 확인 | 정상 복원 후보만 조건부 ON. 직접 인증/BLOCK은 사용자 시작 필요, 오류는 차단 |
| requestStart | 준비·권한·앱·오류·최신 요청 확인 후 ON 저장·같은 버전 ALLOW 확정 | 두 저장과 최신 문맥 확인 후 연결 대기 또는 수집 중. 허용 기록 실패는 접수 차단 |
| requestStop | 즉시 접수 차단·OFF·구간 종료, BLOCK 요청과 DB OFF 저장 | 현재 OFF와 다음 기동 차단 확정을 구분. 양쪽 미확정 경고. 최신 중지가 오래된 ALLOW보다 우선 |
| retryInitialization | 현재 문맥의 FAILED 준비만 원래 진입 이유로 재시도 | READY는 현재 상태, PENDING은 BUSY. 성공 뒤에도 최신 중지/BLOCK을 확인하고 복원 후보만 재개 |
| retryStorage | 현재 storageBlock의 blockId를 지정해 복구 | 접수·완료 모두 같은 블록일 때만 해제. 오래된 블록은 Superseded, 최신 의사가 ON일 때만 재개 |
| retryStopPersistence | 현재 STOP 저장 실패의 failedRequestId를 지정 | 해당 실패·현재 OFF 의사·제어 순서가 유효할 때만 BLOCK/DB OFF 저장 재시도. 지난 실패는 Superseded |
| refreshEnvironment | OS 복귀 등에서 실제 접근 상태·현재 설정 재확인 | 권한 회수는 즉시 중단. 허용됐다는 이유만으로 시작·기동 초기화를 실행하지 않음 |
| setSelectedApps | 선택 저장, 마지막 해제 시 OFF를 같은 트랜잭션으로 처리 | 성공 뒤 해당 앱의 수집 허용·해제 적용. 실패는 저장 설정 유지 |

초기화 전에 요청한 시작은 NOT_INITIALIZED다. 직접 앱 설정·키워드 저장으로 수집 시작 의사를 바꾸지 않는다.

같은 contextId의 준비 연결은 멱등적이다. 완료된 준비를 다시 OFF 초기화하지 않는다. 화면 재구독·중복 재시도·늦은 초기화 결과도 현재 시작 의사를 끄지 못한다.

새 원문 저장 실패마다 새 blockId를 발급한다. 과거 블록의 복구 성공은 이후 발생한 블록을 해제하지 않는다. 새 시작·중지 등으로 과거 STOP 실패가 대체됐다면 그 실패 ID의 재시도는 현재 수집 상태를 바꾸지 않는다. 오류 식별자는 실행 중 상태이며 DB 테이블에 추가하지 않는다. 다음 기동 자동 재개를 막는 허용/차단 제어 메타데이터는 오류 ID와 별개로 ResumeGuardStore에 보존한다.

시작 요청 대기 중에는 접수를 열지 않는다. ON 저장·같은 버전 ALLOW와 최신 요청 확인이 완료된 뒤에만 수집을 허용한다. 중단·로그아웃은 기동 초기화나 다른 저장의 대기 중에도 즉시 접수를 차단한다. 마지막 앱 선택 해제는 중지와 같은 제어 효과를 가지며 오래된 시작 완료가 이를 되돌리지 못한다.

앱 선택 해제 시 그 앱의 활성 연결과 읽기 허가를 종료한다. 다른 앱의 구간은 유지한다. 같은 앱을 다시 선택해도 이전 허가를 재사용하지 않는다.

제어 성공은 현재 수집 상태를 알려 줄 뿐 직접 홈으로 이동하지 않는다. ViewModel·내비게이션 담당이 SetupOrigin에 따라 인증 직후/홈은 홈, 설정은 설정으로 복귀시킨다. Failed·Superseded는 성공 복귀를 일으키지 않는다.

### 6.1 자동 재개의 내부 연결

아래 타입은 내부 설계 경계다. CollectionController의 화면 명령과 CollectionSettings·Room DAO는 유지한다.

```kotlin
interface CollectionPreparationStore {
    suspend fun initializeOff(ownerUid: String): CollectionSettings
    suspend fun readForRestore(ownerUid: String): CollectionSettings
}

interface ResumeGuardStore {
    suspend fun read(ownerUid: String): ResumeGuardRead
    suspend fun writeIfCurrent(
        record: ResumeGuardRecord,
        isCurrent: () -> Boolean
    ): ResumeGuardWrite
}

data class ResumeGuardRecord(
    val formatVersion: Int,
    val ownerUid: String,
    val state: ResumeGuardState, // ALLOW / BLOCK
    val controlRevision: Long?, // ALLOW에만 필수
    val operationId: String
)
```

ResumeGuardRead는 Found/Missing/Invalid/Failed를, ResumeGuardWrite는 Confirmed/Superseded/Failed를 구분한다. Failed에는 안전한 AppError만 담고 경로·UID·원시 예외를 공개하지 않는다. Missing/Invalid는 허용 없음으로 처리해 수동 시작으로 교체할 수 있게 하고, I/O 실패는 조회 오류로 표시한다. readForRestore는 부모를 기본 OFF로 준비하되 기존 행의 ON·버전·선택/규칙을 변경하지 않고 UID 범위 읽기 결과를 반환한다. initializeOff의 기존 강제 OFF 동작은 유지한다.

CollectionCoordinator는 기존 제어 요청 ID·contextId·UID를 묶은 토큰으로 보호 쓰기의 최신 여부를 판단한다. 별도 영속 명령 큐나 복구 스케줄러를 추가하지 않는다. 보호 파일 접근은 어댑터의 앱 수명 Mutex 하나로 읽기/쓰기/실패 정리를 직렬화하고, 실제 파일 쓰기 전후 모두 isCurrent를 검사한다. 이 검사는 짧은 메모리 판정이며 I/O를 호출하지 않는다. admissionLock을 가진 채 파일 Mutex·DB·SDK·티켓 완료를 기다리지 않는다.

BLOCK의 유효성은 인증 활성 여부가 아니라 해당 UID에 대해 접수된 최신 보호 요청으로 검사한다. 따라서 로그아웃 뒤에도 원래 UID의 BLOCK을 완료할 수 있다. ALLOW는 최신 보호/제어 토큰, 실제 현재 인증 문맥, DB ON·controlRevision, 현재 오류 없음이 모두 일치해야 한다. 새 START도 먼저 최신 보호 요청을 등록해 과거 STOP의 늦은 파일 작업이 새로운 허용을 덮어쓰지 못하게 한다. 같은 UID의 재로그인과 다른 UID의 동시 늦은 완료를 각각 검사한다.

STOP은 admissionLock에서 즉시 effectiveDesired=false·구간 종료·최신 토큰 등록을 수행한 뒤 잠금을 놓는다. BLOCK 쓰기는 Application 범위의 I/O 작업으로 별도 요청하고, DB OFF는 기존 FIFO에 접수한다. DB 큐 예약 실패도 BLOCK 요청을 생략하지 않는다. 두 작업의 완료를 명령 시도에 모아 결과를 공개한다. DB 실패인데 BLOCK만 확정됐으면 현재 중지와 다음 기동 차단은 유지하되 DB 저장 성공이라고 표시하지 않는다. BLOCK만 실패하고 DB OFF가 확정돼도 다음 기동은 DB OFF 때문에 중지다. 양쪽 미확정/실패에서만 다음 기동 중지 미보장 안내를 켠다.

START는 기존 쓰기 큐에서 DB ON을 커밋하고, 최신 요청이면 같은 버전의 ALLOW를 확정한다. 그 뒤에만 기존 완료 검증으로 접수를 연다. 최신 STOP이 파일 작업 도중 접수되면 과거 START는 수집을 열지 않으며 뒤따르는 최신 BLOCK이 파일 Mutex에서 정리된다. 최신 BLOCK의 저장이 끝난 뒤에는 오래된 ALLOW 작업이 쓰기 전 토큰 검사에서 거부된다. STOP 저장 확정 전 프로세스 종료의 한계는 기능 4.6절을 따른다.

ON 유지 중 선택 변경으로 controlRevision이 바뀌면 기존 writeSelected 성공 뒤 새 버전 ALLOW를 확정한다. 실패하면 이전 ALLOW의 버전 불일치를 허용하지 않고 접수 차단/오류를 표시한다. 사용자 중지·마지막 앱 해제·권한 회수·새 저장/큐 오류는 BLOCK으로 전이한다. 오류 복구는 기존 blockId와 최신 ON 의사를 확인한 뒤 DB 쓰기 검증·ALLOW 확정을 모두 성공해야 해제한다. 과거 오류·선택·제어 완료가 최신 허용/차단 상태를 바꾸지 못한다.

화면 표시를 위해 기존 ControlWriteFailure와 SignOutReceipt에 restartMayResume: Boolean = false를 추가한다. 이는 현재 실행의 OFF 여부나 DB 저장 성공을 대체하지 않는 안전한 안내 플래그다. 현재 OFF이며 BLOCK/DB OFF가 모두 미확정인 실패 결과일 때만 true이고, 같은 최신 실패에 대해 차단 저장이 확인되면 해제한다. 다른 UID/지난 요청의 완료로 현재 안내를 바꾸지 않는다. CollectionSnapshot.primaryState의 기존 우선순위와 화면 콜백 구조는 유지한다.

준비 재시도는 미확정 경고를 초기화하지 않는다. DB OFF 또는 BLOCK이 확인되기 전에는 같은 문맥의 경고를 유지하며, 현재 OFF 상태에서도 중지 명령으로 재저장할 수 있게 한다. 로그아웃 안내는 인증 종료·DB 저장·차단만 확정된 경우·모두 미확정을 구분하고, 새 인증 요청이나 다른 ACTIVE 문맥 뒤 과거 로그아웃 안내를 게시하지 않는다.

로그아웃의 내부 stopForSignOut은 CommandTicket<CollectionStopReceipt>로 stopPersisted·restartMayResume·안전한 error를 반환한다. DB와 보호 기록의 두 결과를 모두 받은 Applied는 결과 묶음의 전달이며 stopPersisted=true를 뜻하지 않는다. Firebase 인증 종료 뒤 SignOutReceipt로 같은 구분을 전달한다. 같은 UID의 BLOCK은 새 ALLOW 요청이 없으면 진행 중/확정 차단 쓰기를 공유할 수 있으며, 실패한 차단의 재시도는 새 쓰기로 처리한다.

접수된 수집 설정의 실제 쓰기 실패는 저장된 선택·사용자 의사를 보존하면서 storageBlock과 BLOCK으로 새 이벤트를 차단한다. 큐 예약 전에 거절된 초안과 구분한다. DB ON/선택 저장은 커밋됐지만 뒤의 ALLOW가 실패했다면 이미 확인된 DB 설정을 상태에 반영하고 접수를 열지 않는다. 파일 실패를 DB 롤백으로 표시하지 않으며 명시적 시작/저장 경로 복구로만 새 ALLOW를 확정한다.

Application의 기존 lazy runtime을 화면과 실제 NotificationInsightListener.onCreate가 공통으로 참조한다. runtime을 별도로 만들거나 실제 수집에 probe/sample 저장소를 연결하지 않는다. 서비스는 권한 요청 UI를 띄우지 않고 연결 사실과 이벤트를 같은 수집 소유자에 전달한다. Activity 종료/회전/탭 이동은 runtime.close 사유가 아니다. 별도 부팅 Receiver·ForegroundService·WorkManager는 이 설계에 추가하지 않는다.

기동 시 최초 환경 확인은 Coordinator의 준비 시도가 소유한다. 루트의 READY 관측에서 수행하던 최초 refreshEnvironment 호출은 이 준비 경로로 옮겨 중복 실행하지 않는다. 이후 화면 복귀·사용자 재확인은 기존 refreshEnvironment를 사용하며 기동 복원을 다시 실행하지 않는다.

## 7. 플랫폼과 수집 이벤트

### 7.1 플랫폼 포트

| 경계 | 입력·출력 |
| --- | --- |
| 알림 접근 | 현재 권한 확인·설정 화면 열기 결과 |
| 리스너 연결 | 실제 연결·단절 통지 |
| 앱 목록 | 노출 가능한 앱의 packageName·label·아이콘 참조 |
| 시계 | 함께 고정한 관측 epoch 시각·단조 증가 시각. 날짜 표시와 경과 시간 계산을 구분 |
| 활성 알림 | 현재 문맥·구간에서 추적한 키의 존재를 연결된 리스너로 확인. 원문/이벤트 수집을 대신하지 않음 |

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

### 7.1.1 활성 존재 확인

| 모델 | 필드·계약 |
| --- | --- |
| ObservationToken | contextId, activeSessionId?, observationRevision. 수집 제어 경계가 발급한 현재 관측 문맥 |
| ActiveRecordObservation | ref, systemKey, firstObservedMonotonicMillis?, token. 현재 구간 메모리의 원래 연결 |
| CurrentObservationState | token, activeRecords. 같은 소유자가 한 시점에 복사한 현재 구간의 활성 매핑 |
| LiveObservationSource.observe(context) | Flow<LoadState<CurrentObservationState>>. 구독 시작·현재 관측 변경을 전달하는 내부 포트 |
| LiveObservationSource.readCurrent(context) | CommandResult<CurrentObservationState>. 짧은 동기 구역에서 token·활성 매핑을 함께 고정 |
| ActiveKeysRequest | context: UserContext, token, keys: Set<String>. 현재 연결된 키 집합 |
| ActiveNotificationSnapshot | token, activeKeys, checkedAt: EpochMillis, checkedAtMonotonic: MonotonicMillis |

```kotlin
interface ActiveNotificationPort {
    suspend fun queryActiveKeys(
        request: ActiveKeysRequest
    ): CommandResult<ActiveNotificationSnapshot>
}
```

LiveObservationSource는 CollectionSnapshot·활성 매핑과 같은 런타임 소유자가 제공하며 별도 상태 사본을 독립 갱신하지 않는다. 구간이 없으면 activeSessionId=NULL·활성 목록 비어 있음으로 공개한다. Repository는 이 소스의 같은 시점 token·매핑으로 ActiveNotificationPort를 호출한다. UI가 시스템 키나 문맥을 만들어 직접 호출하지 않는다. 어댑터는 리스너 연결 후 요청한 키만 확인하고 필요한 존재 정보만 변환한다. 예외·원문·StatusBarNotification을 반환하지 않는다. [활성 알림 API](https://developer.android.com/reference/android/service/notification/NotificationListenerService#getActiveNotifications(java.lang.String[]))

UID·구간·앱 허용·권한/연결·활성 매핑이 바뀌면 observationRevision이 증가한다. 늦은 조회의 token이 현재와 다르면 해당 결과를 폐기한다. 인증 문맥 변경은 STALE_CONTEXT이고 이전 계정 결과를 새 계정의 못 봄으로 바꿔 표시하지 않는다. 현재 문맥에서 단절/조회 불가는 M의 상태 미확인으로 분류하며 DB 읽기 오류와 구분한다.

활성 목록 부재는 제거 사유 관측이나 삭제 억제 해제가 아니다. DB 키로 과거 활성 연결을 복원하거나 확인한 OS 알림을 새 기록으로 편입하지 않는다. 현재 구간이 없으면 OS 조회 없이 M을 못 봄으로 처리할 수 있다. 이 포트는 CapturePermit·수집 이벤트·쓰기 티켓을 생성하지 않는다.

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
| PostedObservation | 시스템 키·패키지·표시명·제목/본문·category·유형·관측 epoch/단조 시각 |
| RemovedObservation | 시스템 키·패키지·제거 사유·관측 epoch/단조 시각 |
| 경과 시간 값 | 최초 게시와 최초 유효 제거의 같은 구간 단조 시각 차. 갱신으로 시작값을 재설정하지 않고 측정 불가는 NULL |
| CaptureReceipt | ACCEPTED(sequence) · IGNORED(reason) · SUPPRESSION_RELEASED · FAILED(error) |

시각 쌍은 콜백 관측/접수 경계에서 고정하며 DB 작업 완료 시각으로 대체하지 않는다. 깊은 절전을 포함하는 elapsedRealtime 계열 시계를 사용한다. [SystemClock](https://developer.android.com/reference/android/os/SystemClock#elapsedRealtime())

허가를 먼저 얻은 뒤 제공된 텍스트를 복사한다. 허가가 없으면 원문을 읽어 저장·분석하지 않는다. 제출 시에도 문맥·구간·패키지 허용이 여전히 같은지 재확인한다.

CapturePermit은 원문 읽기 자격이며 DB 저장 접수 완료가 아니다. 중단·UID 변경·재연결·해당 앱 선택 해제/재선택으로 무효가 된 허가는 거부한다.

AndroidNotificationEventAdapter는 현재 연결된 서비스 owner와 앱 루트의 CapturePort가 있을 때만 콜백을 변환한다. 포트가 없는 샘플·연결 확인 화면에서는 원문을 읽지 않는다. 샘플 UID나 임의 문맥으로 포트를 연결하지 않는다. 콜백의 epoch 시각과 elapsedRealtime을 고정하고, 패키지·키와 자체 앱 제외를 확인한 뒤 원래 포트에서 읽기 허가를 얻는다. Notification.postTime·when이나 DB 완료 시각으로 관측 시각을 대체하지 않는다.

게시 이벤트는 허가 후 앱 표시명·EXTRA_TITLE·EXTRA_TEXT를 String으로 복사하고 category·FLAG_GROUP_SUMMARY·FLAG_ONGOING_EVENT를 그대로 전달한다. 확장 본문·메시지 목록을 합성하거나 본문 대체값을 만들지 않는다. 미제공·접근/변환 실패인 선택 필드는 NULL로 두며 취소는 전파한다. 제거 이벤트는 API 26 이상의 3인자 onNotificationRemoved에서 받은 reason·패키지·키·시각만 전달하고 Notification 내용이나 표시명을 조회하지 않는다. 제거 콜백의 알림은 내용 일부가 생략될 수 있으므로 본문 존재를 요구하지 않는다. [Android 리스너 콜백](https://developer.android.com/reference/android/service/notification/NotificationListenerService)

복사 후에도 같은 서비스 owner·연결·포트인지 확인하고 짧은 offerPosted/offerRemoved 접수와 바인딩 교체를 직렬화한다. 원문 복사는 바인딩 잠금 밖에서 수행하며 이전 포트의 허가·원문을 새 포트에 넘기지 않는다. 포트는 기존 접수 잠금으로 문맥·구간·앱 허가를 다시 검사한다. 바인딩 잠금에서 호출되는 포트 메서드는 재진입·DB/SDK 조회·대기를 하지 않는다. 이벤트마다 코루틴이나 별도 큐를 만들지 않고 콜백 순서대로 기존 접수 경계에 전달하며, 반환된 접수 실패를 자동 재전송하지 않는다. 검증은 합성 SDK 객체로 미연결·허가 거절·복사 중 소유자 교체·가벼운 제거 이벤트·시각/원문 복사·접수 순서를 확인하고, 실제 콜백 수신과 권한·기기별 제공 범위는 별도로 확인한다.

### 7.2.1 수집 구간과 읽기 허가의 단일 소유

Coordinator의 CollectionRuntimeState는 상태를 공개하기 전에 같은 admissionLock 안에서 현재 인증 문맥·READY·저장 성공한 ON·현재 시작 의사·확인된 권한·실제 연결·선택 앱·환경/저장 오류 없음·큐/작업자 준비를 검사한다. 모두 유효할 때 메모리의 새 수집 구간과 선택 앱별 허용 구간을 만든다. 공개 activeSessionId는 이 소유자가 생성한 값이며 호출자가 넘긴 ID로 구간을 복원하지 않는다. 현재 구간이 열렸다는 사실은 알림 발생·이벤트 접수·DB 저장 성공 건수를 뜻하지 않는다.

구간·허가는 DB·SavedState에 저장하지 않는다. 중지·문맥 해제/전환·권한 회수·단절·환경 확인 실패·저장 오류·작업자 부재는 현재 구간을 종료한다. ON 의사를 유지하는 일시 단절·오류도 구간은 끝나며, 이후 조건이 회복되면 다른 구간 ID를 사용한다. 기동 준비 중·직접 인증 문맥·권한 재허용·앱 재선택만으로 구간을 열지 않는다. 기존 UID 복원도 유효 ALLOW와 현재 조건을 확인한 뒤 새 구간을 연다. 같은 연결 통지·READY 준비 중복·동일 선택 저장은 유효한 구간을 불필요하게 바꾸지 않는다.

부분 선택 변경은 성공 시 해제한 앱의 허가만 제거하고 남은 앱의 전역 구간·앱별 허가를 유지한다. 다시 선택한 앱은 같은 전역 구간이더라도 새로운 appAdmissionId와 새 허가 객체를 받는다. 부분 변경 저장 실패는 저장된 선택의 기존 허가를 유지하며, 마지막 해제는 기존 즉시 OFF 접수 정책에 따라 저장 완료 전에도 모두 폐기한다.

tryAcquirePermit은 현재 인증·큐 상태도 다시 확인해 선택된 외부 앱의 현재 허가만 반환한다. 본 앱·빈 패키지·미선택 앱·조건 미충족은 null이다. 같은 앱 허용 구간에서는 한 객체를 재사용하므로 알림 수만큼 허가를 누적하지 않는다. 큐/작업자 종료를 감지한 ON 실행은 CAPTURE_QUEUE_UNAVAILABLE 블록으로 차단하며 반복 읽기 시 같은 미해결 오류 ID를 유지한다.

validateCapturePermit의 null은 그 접수 순간의 읽기 허가가 유효하다는 뜻이다. ACCEPTED·큐 예약·DB 쓰기 성공으로 해석하지 않는다. 발급자·현재 문맥/구간·대상 패키지·현재 앱 허가 객체의 동일성을 검사하며, 공개 필드만 복사한 구현이나 다른 Coordinator의 객체는 STALE_PERMIT이다. 알 수 없는 구현의 getter를 호출해 인증 값으로 사용하지 않는다. 종료된 구간은 STOPPED, 같은 구간에서 해제한 앱은 UNSELECTED, 재선택 전/다른 구간 객체는 STALE_PERMIT로 제외한다.

후속 offerPosted/offerRemoved는 같은 외부 admissionLock 구역에서 허가를 다시 검증하고 큐 예약·활성 연결 변경을 함께 수행해야 한다. 따로 검증한 뒤 잠금을 풀고 성공 영수증을 반환하는 구조를 쓰지 않는다. 실제 서비스 어댑터는 허가 전에 원문을 읽지 않고, 허가가 있어도 현재 이벤트를 자동 저장·일괄 편입하지 않는다. 활성 recordId 연결·이벤트 큐·쓰기 경계는 7.3절의 별도 계약을 따른다.

### 7.3 접수와 저장의 차이

- ACCEPTED는 같은 동기 접수 구역에서 큐 공간·sequence·원래 ownerUid/recordId·활성 연결 변경까지 확정됐다는 뜻이다. 저장 성공·건수 증가를 뜻하지 않는다.
- IGNORED는 중지·미선택·오래된 허가·억제된 게시·대상 연결 없음 등 정상 제외다.
- 접수된 이벤트는 당시 ownerUid·recordId·순서를 고정한다. 지연 작업에서 현재 UID나 새 활성 기록을 다시 붙이지 않는다.
- 저장 성공 후 조회 스트림이 바뀌면 UI 건수에 반영한다.
- 큐 예약 실패 시 해당 이벤트의 신규 활성 연결·제거 확정을 적용하지 않는다. FAILED를 반환하고 새 blockId로 오류를 공개해 새 접수를 차단·구간 종료한다. 기존 연결의 폐기는 오류에 따른 구간 종료이며 실패한 제거를 관측 완료로 기록하는 효과가 아니다.
- 접수 뒤 DB 실패·작업자 종료도 수집 오류로 공개한다. 이미 반환한 ACCEPTED를 저장 성공으로 취급하지 않는다. 상세 실패·순서 보장은 3.4절을 따른다.
- 원문을 포함한 이벤트를 오류·진단 로그에 출력하지 않는다.

### 7.3.1 게시 이벤트의 접수·저장

offerPosted는 기존 Coordinator/admissionLock 안에서 현재 인증·발급 허가·패키지를 검증하고 같은 SerialCommandQueue 공간을 예약한다. 유효한 허가가 있는데 작업자가 막 종료된 경우에는 정상 IGNORED로 바꾸지 않고 FAILED(CAPTURE_QUEUE_UNAVAILABLE)와 새 저장 오류 블록을 공개한다. 잘못된 시스템 키는 INVALID_INPUT이며 저장 오류 블록을 만들지 않는다. 허가가 없거나 문맥/구간/선택이 끝난 이벤트는 정상 제외다.

큐는 모든 로컬 명령에 하나의 증가 sequence를 부여하며 예약 성공한 항목만 번호를 소비한다. 게시 관측 시각으로 재정렬하지 않는다. 같은 구간의 앱/시스템 키 연결이 없으면 새 recordId를 정하고, 예약 성공 후에만 현재 구간에 등록한다. 연결이 있으면 같은 recordId의 UPDATE를 접수한다. 원래 ownerUid·recordId·게시 스냅샷·최초 단조 시각·접수 순서는 접수 때 고정한다. 구간 종료/앱 해제는 해당 연결을 폐기하며 DB의 과거 시스템 키로 복구하지 않는다.

PostedNotificationStore.writePosted는 고정된 PostedRecordWrite(ref, first, observation, sequence)를 소비한다. RoomPostedNotificationStore는 NotificationWriteDao.writePosted를 호출하고 트랜잭션 밖에서 안전한 WRITE_FAILED/DATA_INVALID로 변환한다. 신규는 충돌 시 중단하는 INSERT이며 UPDATE 대상 없음은 NOT_FOUND다. 같은 키의 늦은 갱신을 새 행으로 전환하지 않는다. 최초 INSERT 등 선행 저장이 실패한 연결의 후속 갱신은 취소하고 자동 재전송하지 않는다. 단순 큐 포화로 거부된 이벤트는 기존 연결 상태를 변경하지 않으며, 앞서 접수한 작업은 원래 순서로 처리한다.

신규 기본 알림은 WAITING, 그룹 요약/지속 알림은 EXCLUDED로 저장한다. 미제공 제목·본문·분류는 NULL이며 광고 판정/점수 계산은 수집 쓰기에서 수행하지 않는다. 제목·본문·분류·자동 분석 대상 여부 변화는 contentVersion과 analysisGeneration을 증가시키고 자동 결과/오류를 비운다. 표시명만 달라지거나 제외 여부가 같은 유형 플래그만 바뀌면 분석 버전·결과·최근 내용 변경 시각을 보존한다. 사용자 판정·최초 관측·제거 정보는 이 쓰기에서 수정하지 않는다.

ACCEPTED는 저장 완료가 아니다. 접수 뒤 저장/작업자 실패는 원래 문맥의 저장 오류로 공개하고, 이전 계정의 늦은 실패로 새 문맥을 차단하지 않는다. 이미 접수한 쓰기는 중지·문맥 전환 뒤에도 원래 UID/기록으로 완료하거나 안전하게 취소한다. DB 조회 스트림만 성공 건수를 반영한다. 게시·제거는 같은 Coordinator/NotificationCapturePort를 사용하며 삭제 억제·실제 Android 서비스의 원문 변환도 같은 접수 소유자에 연결한다.

### 7.4 제거와 삭제 억제

offerRemoved는 현재 문맥·원래 발급 허가·패키지를 같은 admissionLock에서 검사한다. 현재 구간의 연결이 없으면 NO_ACTIVE_RECORD로 정상 제외하며 DB 키로 과거 기록을 검색해 붙이지 않는다. 연결이 있으면 원래 UID/recordId·제거 사유/epoch 시각·경과 시간·sequence를 고정해 게시와 같은 FIFO에 제출한다. 예약 성공 후 그 연결만 닫으므로 뒤따르는 같은 키의 재게시는 새 기록이다. 예약 실패는 DB 제거 확정이나 새 기록 생성 없이 저장 오류로 차단하며, 앞서 접수한 정상 작업은 원래 순서로 처리한다. 연결을 닫은 직후의 중복 제거도 NO_ACTIVE_RECORD로 정상 제외한다.

경과 시간은 최초 게시 접수의 단조 시각과 제거 접수의 단조 시각이 모두 유효하고 같은 구간에 속할 때만 차이로 계산한다. 게시 갱신의 시각으로 시작값을 바꾸지 않는다. 시작/종료 값 없음·음수·역전은 NULL이고, 유효한 동일 시각은 0이다. epoch 시각 차·DB 완료 시각으로 대체하지 않으며 모든 제거 사유에 같은 규칙을 적용한다.

같은 저장 경계의 writeRemoved(RemovedRecordWrite)는 NotificationWriteDao에서 원래 UID/recordId와 출처를 확인하고 제거 시각·사유가 모두 NULL인 행의 세 제거 열만 트랜잭션으로 갱신한다. 이미 제거됐으면 ALREADY_REMOVED, 대상 없으면 NOT_FOUND이며 INSERT하지 않는다. 최초 NULL 경과 시간을 중복 콜백의 값으로 뒤늦게 채우지도 않는다. 제목/본문·분석 버전/결과·수동 판정은 보존한다. 선행 게시 쓰기가 실패한 연결의 제거는 취소하며 원문·시스템 키·SQL 예외를 오류 문자열에 넣지 않는다.

삭제 억제 키가 있는 경우에는 아래 순서대로 그 해제를 먼저 수행한다. 삭제 동작의 억제 등록·장벽과 실제 서비스 주입은 제거의 행 갱신과 구분해 같은 소유자에 연결한다.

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

기록 읽기는 RoomRecordReader.observeRecords/observeRecord에 위임한다. AuthenticatedCollectionRoot.recordReader에는 같은 앱 DB, 공통 CalendarRefreshSource, 리포트와 같은 ActiveNotificationPort를 제공한다. 전체 NotificationRepository를 구성할 때 삭제는 기존 Coordinator, 다른 쓰기는 해당 실제 구현과 결합하며 읽기만 준비됐다는 이유로 미구현 쓰기/분석을 성공 처리하지 않는다.

조회는 현재 인증 문맥을 요청 전·결과 공개 전에 확인한다. 과거 문맥은 STALE_CONTEXT이고 다른 UID의 목록/상세로 바꾸지 않는다. 같은 UID의 다른 contextId도 별개다. Room 관측은 UID 조건을 항상 포함하며 목록은 firstObservedAt 내림차순·recordId 오름차순이다. 기간 경계·유형·앱·최종 판정·리터럴 검색은 같은 SELECT에 적용한다. 미분류는 기본 유형의 최종 판정 NULL이다. 기록 탭의 기본 조회는 BASIC이며, ALL 조회에는 조건에 맞는 제외 유형도 포함한다. 검색의 !·%·_는 이스케이프하고 앱 표시명·제목·본문의 영문 대소문자를 무시한 포함 여부를 확인한다.

목록 구독은 달력 기준이 바뀔 때 같은 queryId로 실제 경계를 다시 계산하고 새 Loading/DAO 구독을 만든다. 전체 기간은 시간 조건을 추가하지 않는다. 구독별 내부 읽기 세대와 현재 문맥을 확인해 취소가 늦은 과거 성공·실패를 버린다. 상세 대상 없음은 Content(NULL), 목록 없음은 빈 RecordListSnapshot이며 SQL 실패는 READ_FAILED, 저장 열거값·근거 손상은 DATA_INVALID다. 오류를 빈 성공으로 대체하지 않고 새 구독으로 재시도한다.

NotificationRecordMapper는 DB 조회가 끝난 뒤 공통 모델로 변환한다. AnalysisReasonsReader는 엄격한 JSON 구문·중복 키·단일 formatVersion=2·필수 필드/자료형·점수 설정 범위와 저장 결과/예외 사유의 일치를 검증한다. 정상 광고의 NULL 점수를 보존하며 손상된 근거를 수동 판정으로 숨기지 않는다. 현재 버전에 맞지 않는 과거 자동 결과는 최종 판정에 쓰지 않는다. 같은 목록의 readAt은 모든 기록의 처리 관측 시각에 공통 적용한다. 저장된 클릭/삭제는 단조 경과 시간의 180000ms 경계를 포함해 바로/나중/시간 모름으로 변환하고 기타 사유는 OTHER_REMOVED다. 현재 OS 존재를 확인하지 못한 미제거 기록은 UNOBSERVED_UNKNOWN이며, 별도 활성 확인 경계 없이 PENDING/LONG_REMAINING을 생성하지 않는다.

읽기 전용 화면은 두 조회 메서드만 가진 RecordReadRepository를 주입받는다. NotificationRepository는 이 계약을 상속해 기존 조회 시그니처를 유지하며 변경/분석 명령을 함께 제공한다. 수집·기록 목록 ViewModel은 전체 삭제를 위해 NotificationRepository와 CollectionController·SessionController·플랫폼 포트를 사용하고 Room/Firebase/리스너 구체 타입을 직접 호출하지 않는다.

RoomNotificationRepository는 같은 RoomRecordReader의 조회를 제공하고, 직접 지정은 기존 FIFO에 접수해 현재 UID와 recordId가 일치하는 행의 user_importance 열만 UPDATE한다. 대상 없음은 NOT_FOUND, 지난 인증 문맥은 STALE_CONTEXT 또는 실행 전 Superseded다. 자동 분석 열·반응·규칙 버전은 유지하며 null은 직접 지정 해제다. 개별·전체 삭제는 기존 CollectionCoordinator 티켓을 직접 반환해 삭제 장벽과 키 억제를 재사용한다. 다른 큐 작업 안에서 삭제 티켓을 기다리지 않는다. 재분석은 기존 AnalysisController에 위임한다.

목록·상세·보관함은 같은 DB를 관측하며 별도 보관함 복사본을 저장하지 않는다. 직접 지정이나 삭제가 확정되면 Room 무효화로 현재 조건의 목록을 다시 읽는다. 상세 쓰기는 결과 대기 중 중복 동작을 막고, 확인되지 않은 결과를 성공이나 원상 복구로 표시하지 않는다. 화면 복귀 상태에는 원문을 넣지 않으며 인증 문맥 변경 시 폐기한다.

- NULL 수동 판정은 자동 판정 사용이다. 자동 중요·미분류·분석 제외 중 어디로 돌아갈지는 실제 현재 데이터로 결정한다.
- 수동 판정은 해당 기록에만 적용하고 자동 결과·반응을 덮어쓰지 않는다.
- deleteRecord는 대상이 없으면 NOT_FOUND다. deleteAll의 정상 0건은 Applied다.
- DeleteReceipt는 삭제 건수를 제공한다. 설정·규칙은 삭제하지 않는다.
- 삭제 접수는 현재 연결·억제 처리와 DB 삭제 순서를 같은 조정 경로에서 보장한다.

기록 Repository의 삭제 명령은 같은 Coordinator의 deleteRecord/deleteAll로 위임한다. 현재 인증 문맥·READY·입력을 검증하고 일반 FIFO 공간을 예약한 뒤에만 보호 효과를 적용한다. 큐 예약 실패는 DB 삭제·활성 연결 종료·억제를 적용하지 않는다. 개별 삭제는 현재 활성 연결의 recordId가 대상과 일치하는 키만 억제하며, 같은 시스템 키의 더 최신 기록을 억제하지 않는다. 전체 삭제는 접수 당시 현재 UID/구간의 활성 키를 억제한다. 시작 의사·다른 앱/새 키의 수집은 유지한다.

큐의 삭제 위치가 장벽이다. 앞서 접수한 원래 UID의 게시/갱신/제거는 완료하거나 안전하게 취소한 뒤 DELETE를 실행하고, 이후 새 키의 쓰기는 뒤따른다. 같은 저장 경계의 deleteRecords(ownerUid, recordId?)는 단일 UID·선택적 기록 ID 범위의 notification_records만 삭제한다. NULL ID는 그 UID 전체이며 부모 설정·선택·중요도·키워드는 삭제하지 않는다. 반환 건수는 커밋한 실제 영향 행 수다. 없는 개별 대상은 NOT_FOUND, 전체 정상 0건은 Applied(DeleteReceipt(0))다. 실행 중 문맥이 바뀌어도 이미 접수한 삭제는 원래 UID로 처리하며 결과는 Superseded로 폐기한다.

삭제 성공·실패 콜백은 억제나 활성 연결을 다시 변경하지 않는다. 접수된 삭제가 실패해도 해당 보호는 일치하는 실제 제거 또는 구간/앱 허용 구간 수명 종료까지 유지하고, DB에 남은 기록과 실패 티켓을 성공 삭제로 표시하지 않는다. 그동안 실제 제거가 억제를 해제하고 새 기록이 생겼다면 과거 완료/실패는 그 키를 다시 억제하지 않는다. 대기 화면의 await 취소는 이미 접수한 삭제를 취소하지 않으며 큐/작업자 종료는 미완료 티켓을 실패 또는 유효한 Superseded로 끝낸다.

억제 중 게시·갱신은 SUPPRESSED로 제외한다. 현재 발급 허가의 실제 제거는 DB 기록 조회·큐 예약 전에 억제 키만 해제하고 SUPPRESSION_RELEASED를 반환한다. 삭제된 행이 없거나 큐가 가득 차도 이 메모리 경로는 반응을 INSERT하거나 제거 열을 갱신하지 않는다. 이후 같은 키의 게시만 새 recordId를 받는다. 과거 문맥/구간/앱 허가의 제거는 새 억제를 해제하지 못한다. 구간/앱 선택 해제로 보호가 폐기되는 것은 실제 제거를 관측한 것으로 기록하지 않는다.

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

observeRules의 RuleCatalog는 화면용이다. 키워드와 앱 중요도를 서로 다른 관측 Flow에서 합칠 수 있지만, 이 결과나 여러 화면 Flow의 최신 값으로 분석 입력을 만들지 않는다. AnalysisInput은 9.2절의 단일 DB 트랜잭션에서 별도로 읽는다.

추천 키워드 칩은 기존 createKeyword에 명시적으로 선택한 문구·방향을 전달한다. 목록 비어 있음과 조회 실패를 구분하고 미선택 키워드를 자동 생성하지 않는다.

### 8.3 판정 기준 점수

```kotlin
interface ScoringSettingsRepository {
    fun observeScoring(context: UserContext): Flow<LoadState<ScoringSettings>>
    fun setScoring(
        context: UserContext,
        settings: ScoringSettings
    ): CommandTicket<ScoringSettings>
}
```

기본값 복원은 setScoring(context, ScoringSettings.DEFAULT)다. 별도의 reset 메서드나 공개 규칙 버전 래퍼를 요구하지 않는다. 키워드·앱 중요도는 기존 RuleRepository를 사용한다.

앱의 UI 주입 경계는 `scoringSettings: ScoringSettingsRepository`로 점수 저장소를 제공한다. 개발용 합성 저장소도 같은 계약을 사용하고, 조회 오류·문맥 오류·미연결 쓰기를 기본값 조회나 저장 성공으로 바꾸지 않는다.

세 점수는 범위·5점 단위를 모두 검증한 한 설정 묶음이다. 기본 복원은 40/20/5로 같은 저장 경로를 사용한다. 실제 변경만 rulesRevision을 한 번 증가시키고 키워드·앱 중요도·선택·controlRevision은 보존한다. 동일 설정 저장은 버전을 올리지 않는다. 조회 실패·손상된 설정을 기본값으로 성공 처리하지 않는다. 이전 전체 user_preferences 행으로 다른 필드의 최근 변경을 덮어쓰지 않는다.

저장 성공 뒤 새로 시작하는 분석은 새 스냅샷을 쓴다. 진행 중인 분석은 시작 입력으로 완료할 수 있으며 완료된 과거 기록은 유지한다. 기존 실패 기록의 명시적 재시도도 최신 설정으로 새 분석을 시작한다.

### 8.4 Room 저장 어댑터

| 저장 경계 | DB 연결 | 계약 |
| --- | --- | --- |
| ScoringSettingsStore.observe(ownerUid) / write(ownerUid, settings) | user_preferences의 keyword_points·app_points·category_points | 세 열 모두 NULL일 때만 미저장 null. 세 값 원자 저장·실제 변경 시 rules_revision 증가 |
| AppImportanceStore.observe(ownerUid) / write(ownerUid, packageName, importance) | 별도 app_importance 테이블 | 정상 미설정은 빈 맵. NORMAL은 해당 중요도 행 삭제. 수집 선택 테이블 보존·실제 변경 시 rules_revision 증가 |
| KeywordStore.observe(ownerUid) / insert(rule) / update(rule) / delete(ownerUid, keywordId) | keyword_rules와 user_preferences.rules_revision | StoredKeywords(keywords, rulesRevision), 정렬·UNIQUE·변경과 버전의 원자성 유지. update/delete의 대상 없음은 false |

미저장 점수는 저장소의 정상 조회에서만 ScoringSettings.DEFAULT로 해석한다. 준비되지 않은 사용자 공간·부분 NULL·범위 손상·조회 실패를 미저장으로 바꾸지 않는다. Store의 쓰기는 커밋을 마친 뒤 반환하고 실패는 예외로 전달한다. 공개 명령은 해당 결과를 티켓으로 변환한다. 분석 입력은 이 화면용 observe들을 조합하지 않고 같은 Room 읽기 트랜잭션에서 확정한다.

Room·Repository 연결은 앱 수준 수명으로 주입하며 실제 저장 명령은 3.4절의 공통 접수를 거친다. 화면의 await 취소는 이미 접수한 쓰기를 취소하지 않는다. 메모리 샘플과 실제 Room 어댑터의 주입 경로를 구분한다.

## 9. 분석 경계

### 9.1 모델과 계산

| 모델 | 필드 |
| --- | --- |
| AnalysisAttemptRef | RecordRef, contentVersion, generation |
| AnalysisInput | attempt, 불변 NotificationContent(category 포함), appImportance, activeKeywords, scoring: ScoringSettings, rulesRevision, algorithmVersion |
| AnalysisOutput | score?, autoImportance, reasons, algorithmVersion |
| AnalysisReasons | formatVersion=2, baseScore=30, scoring: ScoringSettings, app/increase/decrease/categoryContribution, category?, matchedKeywords, exceptionReasons |
| MatchedKeyword | keywordId, phrase, direction |
| AnalysisPreparation | READY(input) · SKIPPED(reason) · FAILED(error) |
| ApplyOutcome | APPLIED · IGNORED_STALE · IGNORED_MISSING |

```kotlin
interface ImportanceAnalyzer {
    fun analyze(input: AnalysisInput): AnalysisOutput
}
```

출력에는 소유자·recordId를 임의 지정하는 필드를 두지 않는다. AnalysisRunner가 원래 입력의 attempt로 반영한다.

동일 입력·버전은 동일 결과를 반환한다. 그룹 요약·지속 알림을 먼저 제외한다. 나머지에서 제목 또는 본문 trim 후 '(광고)' 시작이면 score=NULL·autoImportance=NORMAL·exceptionReasons={AD_LABEL}로 확정한다. 광고의 참고 점수를 억지로 계산하지 않는다.

광고도 같은 AnalysisReasons 형식을 사용한다. baseScore·scoring·category는 입력 기준을 보존하고, 기여값은 모두 0·matchedKeywords는 빈 목록이다. 이는 미적용 항목의 표현이며 합계 30점이나 0점으로 표시하지 않는다. 상세에서는 광고 사유만 표시한다. 광고 일치 필드나 별도 근거 하위 타입을 추가로 요구하지 않는다.

그 외는 출발점 30에 당시 앱/키워드/분류 기여를 더해 0~100으로 제한한다. 제목만 있는 알림도 계산하며 내용 없음·양방향 충돌은 참고 점수와 함께 확인 필요다. 분류 원값·증감 분류 목록·광고 우선순위·60/40 기준선은 기능 명세 8.1절을 사용한다. 판정 기준 점수가 0인 항목은 표시에서 생략하되 스냅샷을 바꾸지 않는다.

reasons의 형식·예외 사유·scoring·category와 알고리즘 버전이 원래 입력과 일치해야 한다. 입력 algorithmVersion은 RuleBasedImportanceAnalyzer.ALGORITHM_VERSION을 사용한다. 광고 사유를 분석 실패 코드로 저장하지 않는다. 사용자 판정은 자동 결과와 독립적으로 유지한다.

### 9.2 내부 저장 경계

| 내부 동작 | 입력 | 결과·조건 |
| --- | --- | --- |
| prepareAnalysis | RecordRef | 존재·UID·대상 확인, 같은 트랜잭션의 내용/분류·규칙·세 점수 읽기, RUNNING·generation 증가 후 READY |
| applyAnalysis | 원래 불변 AnalysisInput, output | input.attempt의 존재·UID·contentVersion·generation·RUNNING 일치 시 분기별 결과 검증 후 분석 열만 갱신 |
| applyAnalysisFailure | attempt, 제어된 오류 코드 | 같은 조건에서만 FAILED. 오래된 실패는 새 성공을 덮어쓰지 않음 |
| recoverInterruptedAnalysis | 현재 UserContext | 새 작업 전 직렬화, 남은 RUNNING 무효화·실패 표시, 해당 UID만 처리 |

실제 DAO는 이 내부 경계를 구현한다. UI·분석기가 직접 호출하지 않는다. 통합 시 내부 applyAnalysis(input: AnalysisInput, output: AnalysisOutput)로 연결해 원래 input의 규칙 버전·앱 중요도·사용 설정·알고리즘 버전을 저장한다. AnalysisRunner는 prepareAnalysis가 반환한 입력을 계산과 저장에 같은 불변 객체로 전달한다. 현재 설정을 다시 읽어 과거 계산의 근거를 만들거나 output이 임의 대상/스냅샷을 지정하게 하지 않는다. 이 변경은 내부 AnalysisStore 경계에 한정하며 ImportanceAnalyzer의 입출력은 유지한다.

AD_LABEL은 점수 NULL·NORMAL·광고 사유·0 기여와 원래 입력의 광고 시작 조건을 검증한다. 나머지는 0~100 점수·실제 기여·예외 판정을 검증한다. appImportanceUsed는 두 경우 모두 input.appImportance다. DB 내부의 analysis_decision_rule은 사유에서 AD_LABEL 또는 SCORED로 결정하며 공개 모델에 decisionRule을 추가하지 않는다. JSON codec 오류는 DATA_INVALID이며 정상 일반이나 0점으로 바꾸지 않는다.

스냅샷 확보 실패는 계산 실패와 구분한다. DB 쓰기가 가능할 때만 보호 조건으로 실패 상태를 저장하며, DB 자체 오류면 저장소 오류로 안내한다.

계산은 트랜잭션·UI 스레드 밖에서 수행한다. 결과가 0행에 반영되면 정상 폐기하고 INSERT하지 않는다. rulesRevision이 이후 바뀌었다는 이유만으로 시작 당시 스냅샷 결과를 거부하지 않는다.

키워드·앱 중요도·판정 기준의 Room 어댑터는 기존 Store 계약을 구현한다. RuleCommands는 별도 작업자가 아닌 같은 SerialCommandQueue의 접수 연결이며 요청/실행/결과 공개의 현재 문맥을 검사한다. 키워드 정규화·중복·대상 없음·동일값 무변경은 공통 문구 함수와 트랜잭션으로 처리한다. 규칙 행 변경과 rulesRevision 증가는 원자적이고 수집 선택·controlRevision·기록을 덮어쓰지 않는다. 화면용 Flow 조합은 분석 입력의 대체물이 아니다.

AnalysisController는 현재 문맥의 분석 오류 상태와 retryAnalysis(context, recordId)만 제공한다. Applied는 스냅샷이 준비되어 새 시도가 시작됐다는 뜻이다. Runner는 현재 UID의 중단 상태 정리를 새 준비 전에 같은 큐에서 한 번 보장하고, WAITING만 자동 등록한다. 자동 후보는 prepareAnalysis(ref, expectedWaiting)의 원래 버전/세대·WAITING 조건을 시작 트랜잭션 안에서 검사한다. 오래된 후보가 이미 완료된 기록을 자동 재분석하지 않으며, 명시적 재시도만 최신 기록을 새 세대로 준비한다. 계산은 Room 트랜잭션 밖에서 수행하고 원래 입력을 그대로 조건부 결과 저장에 넘긴다.

분석 결과 검증은 현재 규칙을 다시 조회하지 않고 고정한 입력과 같은 순수 분석기 계약을 사용한다. 단일 v2 JSON 쓰기는 엄격한 공통 읽기 codec으로도 검증하고 광고의 NULL 점수를 보존한다. 시작·완료·실패·중단 정리는 분석 열만 변경한다. 내용 버전/세대/상태/기본 유형이 바뀌거나 기록이 삭제됐다면 결과는 정상 폐기하며 새 행을 만들지 않는다. 규칙 편집은 과거 완료 기록을 자동 대기 상태로 바꾸지 않는다.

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
| ReactionCounts | c(C), d(D), o(O), m(M), observedClickPercent?. 비율 필드는 공개 형식 호환용이며 리포트에 사용하지 않음 |
| ProcessingObservation | kind: ProcessingKind, elapsedMillis?, asOf: EpochMillis. 같은 조회의 기준 시각 |
| ProcessingCounts | counts: Map<ProcessingKind, Long>. 10개 종류의 비음수 건수를 모두 명시하며 누락한 종류를 자동 0으로 보충하지 않음. 합=N, C/D/M의 각 세부 합도 해당 반응 건수와 같음 |
| TimingSummary | validSampleCount, excludedCount, meanMillis?. 선택 평균의 공개 형식 |
| StatisticsSnapshot | scope, valueCounts, appStats, reactionCounts, timing?, readAt |
| HomeSnapshot | contextId, queryId, todayScope: ResolvedScope, 오늘 요약, 전체 기간 A/R/N·키워드 수·최근 중요, readAt |

처리 방식 공통 계약은 위 공개 모델에 다음 필드를 포함한다. ProcessingKind·ProcessingObservation·ProcessingCounts와 7.1.1절의 활성 조회 포트도 같은 연결 범위에 포함한다.

| 모델 | 통합 확장 | 기준 |
| --- | --- | --- |
| NotificationRecord | processing: ProcessingObservation | 기록·상세·리포트의 같은 조회 시각 기준 |
| AppStat | processingCounts: ProcessingCounts | 해당 앱의 기본 건수와 합 일치 |
| StatisticsSnapshot | processingCounts: ProcessingCounts, timingByKind: Map<ProcessingKind, TimingSummary>?, longRemaining: List<NotificationRecord> 최대 5건 | 10종 합=N, 오래 남은 목록과 같은 readAt |

timingByKind는 ProcessingKind별 TimingSummary다. 이때 excludedCount는 해당 그룹의 시간 모름 수로 정의한다. 기존 timing은 선택 평균의 호환 필드로 두며 처리 방식 필수 집계를 대신하지 않는다. observedClickPercent는 기존 호출 호환을 위해 유지할 수 있지만 클릭률·열람률·대표 반응 비율을 표시하거나 분석 점수에 쓰지 않는다.

위 확장은 통합 담당자가 공통 타입·Repository 변환·화면 호출부·합성 샘플을 함께 반영한다. 실제 조회 경로에 연결하기 전 필수 집계값을 채워야 하며 기본값 0이나 NULL로 계산 완료를 대신하지 않는다. 저장 경계·원문 수집·리포트 연결의 단계는 구분하되 최종 완료 조건은 유지한다.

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

HomeSnapshot의 오늘·전체 기간 수치는 같은 DB 읽기 기준으로 묶는다. 리포트의 가치·앱별·반응과 처리 방식은 같은 고정 DB 읽기 및 10.4절의 관측 기준을 사용한다. 각 수치를 독립 Flow의 최근 값만으로 합치지 않는다. 화면 이름은 리포트이며 observeStatistics/StatisticsSnapshot 이름은 공통 계약에서 유지한다.

- T=X+I+G+R+U, N=I+G+R+U, N=C+D+O+M을 유지한다.
- A는 전체 최종 중요이며 X의 수동 중요를 포함한다. I는 BASIC 중요다.
- 앱별 합계는 N, 앱별 중요 합계는 I다.
- 키워드 카드는 비활성 포함이다.
- 판정·처리 방식 분포의 분모는 N, 앱별 처리 방식은 해당 앱의 기본 건수다. 분모 0은 0%·대상 없음으로 표시한다. 클릭률·열람률·읽음으로 오표기하지 않는다.
- 처리 방식 10종의 합은 N이며 C/D/O/M과 같은 대상에서 파생한다. 시간 모름 C/D도 반응 건수에 남긴다.
- timingByKind는 평균 표시 선택 기능 미구현이면 NULL이다. 구현 시 각 그룹의 유효 표본·시간 모름·평균을 반환하고 표본 0의 평균은 NULL이다. 경과 시간 측정과 처리 방식 분류는 필수다.
- longRemaining은 현재 LONG_REMAINING 기록의 유효 경과 시간 내림차순, 동률은 firstObservedAt·recordId 오름차순으로 최대 5건이다. 같은 처리 방식 기준 시각을 사용한다.
- 날짜·시간대 변경은 10.3절의 CalendarRefreshSource에서 시작해 DB 변경과 별도로 재조회한다. 공개 queryId는 구독 동안 유지하고 호출 측이 새 구독을 시작할 때 교체한다.

수집 상태와 HomeSnapshot은 독립 영역으로 함께 표시할 수 있다. 이 경우에도 한 HomeSnapshot 내부 지표의 일관성은 유지한다.

RoomSummaryRepository는 SummaryReadDao에서 UID별 projection 행과 키워드 수를 같은 읽기 트랜잭션으로 가져온다. 트랜잭션 밖에서 현재 기간을 적용하고 공통 근거를 검증·변환한 뒤 같은 행 집합에서 가치·앱별·반응·처리 방식 수치를 계산한다. notification_records와 keyword_rules의 관측 변경은 행 ID가 그대로여도 재조회 계기로 사용한다. 오류는 빈 집계로 대체하지 않는다.

기록 목록·상세·리포트의 현재 상태 분류는 공통 LiveRecordProcessing을 거쳐 같은 CollectionCoordinator와 AndroidActiveNotificationPort를 사용한다. 수집 구간·문맥·관측 revision이 일치하는 미제거 기본 알림의 기존 연결 키만 조회하고, 조회 전후 토큰이 바뀌면 현재 활성 근거를 폐기한다. DB에 이미 저장한 제거 반응은 활성 키보다 우선한다. OS 확인 실패는 해당 미제거 기록의 현재 상태 모름으로 처리하며 정상 조회를 실패로 바꾸지 않는다. 구독 중 관측 변경과 1분 간격에 단조 경과 시간을 다시 확인하며 리포트는 명시적 새로고침도 지원한다.

홈·리포트 지표에서 연 기록 목록은 상대 기간·유형·판정·앱 조건과 상위 복귀 대상을 유지한다. 상세의 실제 진입 대상은 홈·기록·보관함·리포트를 구분하며, 리포트 → 목록 → 상세의 역순 복귀는 기존 리포트 기간·스크롤로 돌아온다. 직접 하단 탭 선택은 해당 탭의 기본 조건을 사용하고 상위 복귀 문맥을 해제한다. 인증 문맥 변경 시 이전 화면 상태를 재사용하지 않는다.

관측 변경과 활성 키 확인은 [Room 관측 조회](https://developer.android.com/training/data-storage/room/async-queries), [NotificationListenerService 키별 활성 조회](https://developer.android.com/reference/android/service/notification/NotificationListenerService#getActiveNotifications(java.lang.String[]))의 플랫폼 경계를 따른다.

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

### 10.4 처리 방식의 라이브 읽기

DB의 원본 반응을 고정한 뒤 ProcessingClassifier의 공통 계산으로 기록·상세·리포트에 같은 분류를 제공한다. 분류별 조건은 [DB 설계 9.4절](./NotificationInsight-database-design.md#94-처리-방식과-현재-활성-확인)을 따른다. C/D의 180000ms는 바로에 포함하고, M의 1800000ms는 오래 남아 있음에 포함한다. O는 하나의 기타 제거 범주다.

1. 현재 context·상대 기간·ObservationToken·활성 recordId 매핑을 고정한다. 이 읽기 이전에 접수한 관련 쓰기의 완료/실패를 조정 경로에서 확인한다.
2. 같은 DB 읽기 스냅샷으로 대상·판정·반응을 읽는다. OS 호출이나 JSON 검증을 기다리며 트랜잭션을 유지하지 않는다.
3. 연결된 리스너가 현재 매핑의 알려진 키만 확인한다. 확인 시각의 epoch/단조 시각을 함께 고정하고 현재 M의 경과 시간을 최초 단조 시작값에서 계산한다.
4. 공개 전 현재 contextId·queryId·calendarRevision·내부 readGeneration과 ObservationToken을 확인한다. 과거 문맥 결과는 폐기하고 현재 관측이 바뀐 경우 새 읽기로 재구성한다. 반복 실패는 무한 재시도하지 않고 현재 M을 못 봄으로 반환할 수 있다.
5. 같은 readAt으로 기록 처리 방식·총합·앱별 분포·오래 남아 있는 목록을 묶어 공개한다. DB 읽기/JSON 오류는 못 봄·0건으로 숨기지 않고 LoadState.Error로 처리한다.

M은 현재 구간 매핑·OS 존재·유효 시작값이 모두 확인된 경우만 PENDING/LONG_REMAINING이다. 수집 중지·단절·재시작·키 조회 실패·시작값 무효는 UNOBSERVED_UNKNOWN이다. 이를 실제 미열람이나 삭제로 추정하지 않는다. 이미 저장된 C/D/O의 반응과 유효 제거 시간은 구간 종료 뒤에도 유지한다.

조회 시작·전경 복귀·현재 관측 변경·M의 다음 30분 경계에서 내부 readGeneration을 갱신한다. DB 변경만 기다리거나 날짜 경계와 혼동하지 않는다. 백그라운드 정확 실행은 요구하지 않고 복귀 시 재확인한다. 공개 queryId는 같은 구독에서 유지한다. 구간/권한 변화로 새 값이 필요할 때 이전 라이브 결과를 현재 확인값으로 재사용하지 않는다.

원문 JSON은 DB 읽기 스냅샷으로 가져온 뒤 트랜잭션 밖에서 검증하고, 같은 읽기의 지표와 함께 공개한다. 손상된 근거가 있으면 해당 조회의 목록·상세·집계를 정상 확정값으로 공개하지 않는다. SQL 집계 성공만으로 codec 검증이 성공했다고 가정하지 않는다.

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
| 새 프로세스 | 접수 차단 → 인증/진입 이유 확인 → 설정·재개 보호·환경 확인 → 복원 후보만 새 구간, 나머지는 중지/오류 |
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
| RuleRepository | 진승재(키워드)·김현우(앱 중요도), Room 연결 양승훈 | 같은 규칙 모델·부분 변경·rulesRevision |
| ScoringSettingsRepository | 김현우, Room 연결 양승훈 | 세 점수·기본 복원·미저장/실패 구분·버전 원자 증가 |
| ImportanceAnalyzer | 김현우 | 불변 입력·결정적 점수·근거 |
| AnalysisRunner·조건부 저장 | 양승훈 | 원래 AnalysisInput 전달·내용 버전·generation, 분석 규칙은 김현우 계약 사용 |
| 보관함 ViewModel·수동 판정 | 진승재 | 현재 유효 결과·복귀 문맥 |
| Home·리포트·SummaryRepository | 김현우, 집계/활성 연결 양승훈 | A/I·처리 방식 분모·DB/현재 관측의 스냅샷 |

공통 모델·인터페이스는 구현 패키지와 분리해 세 담당이 함께 참조한다. 공유 타입에 특정 화면·Room·Firebase 객체를 넣지 않는다. 기존 초안의 이름·코드는 이 계약과 맞는 부분만 검토해 사용한다.

UI·분석 개발용 샘플은 합성 데이터와 가짜 구현을 주입한다. 가짜 인증·샘플 저장소를 실제 개인 알림 수집이나 실사용 DB에 연결하지 않는다.

## 14. 인터페이스 완료 조건

아래는 후속 구현·계약 검증 기준이다. 실제 테스트 실행 결과가 아니다.

| 확인 ID | 시나리오 | 기대 결과 | 근거 |
| --- | --- | --- | --- |
| IFC-01 | 기존 UID 저장 ON·허용 기록·화면 없는 기동/차단 상태 | 현재 조건 충족한 복원 후보만 재개. 조기 연결·직접 인증·OFF/BLOCK/보호 기록 없음·불일치는 우회 불가 | AC-19, FLOW-24, DB-18 |
| IFC-02 | 같은 인증 문맥의 UI 재생성·토큰 갱신 | contextId 유지, 기동 준비·자동 재개·루트 이동 반복 없음 | FLOW-25 |
| IFC-03 | 중지 저장 실패·보호 기록·늦은 시작 완료 | 즉시 OFF, BLOCK 또는 DB OFF 확정으로 다음 기동 차단. 양쪽 미확정은 경고, 늦은 ALLOW 거부 | AC-19, FLOW-20~22, DB-19 |
| IFC-04 | 기동 준비 대기·오류·재시도·UID 변경 | 준비 전 접수 차단. 원래 진입 이유·현재 UID·최신 의사·보호 기록을 재확인한 복원 후보만 재개 | AC-19, FLOW-25, DB-19 |
| IFC-05 | 허가 후 UID·구간·앱 선택 변경 | 오래된 CapturePermit 제출 거부·다른 계정 귀속 없음 | AUTH-04~05, COL-03 |
| IFC-06 | 억제 중 게시·실제 제거·새 게시 | 제거 전에 무시, 행 조회 전 해제, 새 recordId | AC-20, DB-20~21 |
| IFC-07 | 중복 제거·같은 키의 새 기록 | 원래 recordId 최초 제거만 반영 | COL-07~08, DB-10 |
| IFC-08 | 기록 삭제와 지연 INSERT·분석 | 삭제 장벽 유지·결과 폐기·복원 없음 | DB-08~09 |
| IFC-09 | 재시도 중 이전 분석 성공·실패 도착 | 내용 버전·generation으로 오래된 결과 폐기 | DB-06 |
| IFC-10 | 규칙·점수 저장 중 분석 완료 | 원래 AnalysisInput으로 버전·앱 중요도·설정을 저장, rulesRevision 변경만으로 결과 거부 없음 | DB-07 |
| IFC-11 | 수동 판정·자동 결과 반영 동시 처리 | 사용자 판정 보존·원래 계정만 변경 | ANL-07~08, ARC-03 |
| IFC-12 | 정상 빈 결과·대상 없음·읽기 오류 | 빈 목록·NULL과 Error 구분 | STAT-08~09 |
| IFC-13 | 이전 UID·기간의 늦은 조회 | 현재 화면에 표시하지 않음 | FLOW-10, STAT-09 |
| IFC-14 | 홈·리포트·연결 목록 | T/N/A/I·반응/처리 방식 불변식·범위 일치 | STAT-01~07, STAT-12, DB-12 |
| IFC-15 | 상세·수집 준비 진입 경로 | 저장 결과와 복귀 문맥 분리, 늦은 결과로 재이동 없음 | FLOW-16~19 |
| IFC-16 | UI 구독·await 취소 | 취소를 오류로 오인하지 않고 이미 접수한 보호 작업 유지 | DB-08, FLOW-21 |
| IFC-17 | 로그아웃 성공·중지 설정 저장 실패 | 인증 종료·개인 화면 제거, 저장/차단 확정 여부를 구분하고 양쪽 미확정 경고. 다음 직접 로그인은 OFF | AUTH-03, AC-19 |
| IFC-18 | 샘플 UI와 실제 수집 | 같은 계약을 사용하되 가짜 UID·합성 데이터 혼합 없음 | STAT-10 |
| IFC-19 | 준비 완료·시작 후 초기화 중복 호출 | READY는 현재 상태 반환, OFF 재저장·수집 중단 없음 | AC-19, FLOW-27, DB-19 |
| IFC-20 | 새 시작 뒤 과거 STOP 실패 재시도 | 실패 ID·현재 의사 검증 후 Superseded, 최신 시작 상태 유지 | FLOW-28, DB-23 |
| IFC-21 | 복구 중 새로운 저장 오류 발생 | 이전 blockId의 성공이 새 블록을 해제하지 않음 | FLOW-28, DB-22 |
| IFC-22 | 문구 정규화·중복·일치 | 표시 대소문자 보존, ASCII 영문 변환·내부 공백·리터럴 일치 기준 공유 | KEY-06~07, ANL-04 |
| IFC-23 | 명령 큐 포화·닫힘·작업자 부재·중복 await | 완료된 실패 티켓, 일반 명령 미접수 효과 없음, 중지의 즉시 차단 유지, 같은 티켓 최종 결과 동일 | AC-21, FLOW-29, DB-24 |
| IFC-24 | 동시 제출·게시→제거→재게시·삭제 장벽 | 동기 접수 sequence 순서·원래 ID 유지, 실패 예약의 유령 연결/억제 없음, 삭제 복원 없음 | AC-21, DB-24~25 |
| IFC-25 | 이벤트 큐 포화·접수 후 작업자 종료·복구 | FAILED/수집 오류 공개·차단, 미완료 티켓 방치 없음, 자동 재전송/재개 없음, 최신 blockId만 복구 | AC-21, FLOW-29, DB-25 |
| IFC-26 | DB 변경 없는 자정·시각/시간대 변경·전경 복귀 | 달력 소스→Repository→새 DAO 조회, 공개 queryId 유지·내부 세대 증가, 이전 결과 차단·현재 scope의 지표 이동만 허용 | AC-22, FLOW-30, DB-26 |
| IFC-27 | 판정 기준 저장·복원·실패·진행 분석 | 실제 변경만 규칙 버전 증가, 고정한 설정으로 완료·과거 근거 유지 | CFG-01~06, AC-23, DB-27 |
| IFC-28 | 광고 결과·score NULL·직접 지정 | 정상 AD_LABEL/NORMAL·단일 근거 형식·입력 앱 중요도 보존, 가짜 계산 없음·사용자 판정 우선 | ANL-05~06, AC-04, DB-28 |
| IFC-29 | 분류만 갱신·이전 결과 도착 | 내용 버전/generation으로 이전 분류 결과 거부 | COL-06, ANL-07~08, DB-29 |
| IFC-30 | 클릭/삭제 3분·시각 변경·중복 제거 | 단조 경과 시간·경계 포함·한 번 저장, NULL은 시간 모름 | AC-09, AC-24, DB-30 |
| IFC-31 | 활성 조회 중 단절·UID/구간 변경·키 재사용 | 과거 token 폐기·현재 매핑만 조회, 기록 편입/제거 추정/억제 해제 없음 | STAT-06, AC-24, DB-31 |
| IFC-32 | DB 변경 없는 30분 경계·복귀·느린 조회 | 같은 기준 시각으로 재조회·현재 세대만 공개·분포 합=N | STAT-06, STAT-12~13, DB-32 |
| IFC-33 | 세 Store의 Room 연결·미저장·동일값·실패 | 공개 API 유지, 점수 NULL/기본값 구분·중요도 초기화의 선택 보존·변경과 버전 원자성 | CFG-01~06, APP-03~05, KEY-08~09, DB-27, DB-33 |
| IFC-34 | 과거 인증 문맥의 규칙 조회·쓰기·큐 실패 | 접수 전 STALE_CONTEXT, 새 UID에 과거 결과 미공개, 정상 접수 순서·실패 티켓 유지 | AUTH-04~05, AC-21, DB-24~25, DB-34 |

작업·담당·선행 조건은 구현 계획을 따른다. 이 문서는 연결 계약과 검증 기준을 정의한다.
