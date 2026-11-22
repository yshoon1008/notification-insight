# T-04 내부 저장 계약

이 계약은 `data/local`의 내부 DAO에 적용한다. 공개 Controller·Repository 계약을 변경하지 않으며, 인증·화면에서 DAO를 직접 호출하는 경로를 만들지 않는다.

## 공통 경계

- 모든 연산은 명시적 `ownerUid`를 받는다. 단건 기록 조회는 `ownerUid`와 `recordId`를 함께 사용한다. UID 없는 전체 조회·전체 삭제를 제공하지 않는다.
- 비어 있는 식별자, 음수 버전, 허용되지 않은 enum 값은 거부한다. 버전을 음수로 순환시키지 않는다.
- 확인된 UID·현재 contextId·명령 최신성은 호출 계층이 검사한다. DAO가 UID 문자열이나 부모 행 존재만으로 인증 성공을 판단하지 않는다.
- Room/SQLite 오류는 정상 빈 결과나 기본 설정으로 바꾸지 않는다. 취소는 전파하고, 원시 예외·SQL·개인 내용이 섞인 메시지는 사용자 오류로 공개하지 않는다.
- 트랜잭션 안의 예외를 잡아 정상 결과로 바꾸면서 일부 쓰기를 커밋하지 않는다. 실패는 트랜잭션 밖에서 제어된 오류로 변환한다.
- DAO는 앱 범위 소유자가 공유한 같은 DB에서 제공한다. 개별 저장소·화면·계정 전환에서 DB를 생성·종료하지 않는다. 동시 생성·테스트 분리·종료 책임은 [DB 객체의 소유와 수명](../data-model.md#db-객체의-소유와-수명)을 따른다.

## 설정 읽기

내부 snapshot은 부모의 수집 요청·제어/규칙 버전·세 점수와 해당 UID의 수집 선택·앱 중요도를 함께 읽는다. 여러 SELECT이면 같은 읽기 트랜잭션으로 묶는다. 점수와 중요도는 공개 이름 keywordPoints/appPoints/categoryPoints·AppImportance에 매핑한다.

| 상황 | 의미 |
| --- | --- |
| 부모 있음·선택 행 없음 | 해당 앱은 선택 안 됨 |
| 부모 있음·중요도 행 없음 | 해당 앱은 NORMAL. 조회 실패와 구분 |
| 부모 있음·세 점수 모두 NULL | 정상 미저장. Store 조회는 null, 공개 저장소·분석 입력은 DEFAULT로 해석 |
| 부분 NULL·범위/5점 단위 손상 | 데이터 오류. DEFAULT나 정상 미저장으로 바꾸지 않음 |
| 부모 없음 | 사용자 공간 미준비. 자동으로 인증 성공 또는 빈 계정으로 취급하지 않음 |
| SQL·변환 실패 | 읽기 실패. 미설정과 구분 |

부모 읽기·View 조회·DB 재개방은 수집 의사를 변경하지 않는다.

## PreferencesDao 연산

내부 호출은 다음 시그니처를 사용한다. 공개 Controller·Repository를 대체하지 않으며 DAO 접근자는 같은 NotificationInsightDatabase에서 얻는다.

```kotlin
// NotificationInsightDatabase
fun preferencesDao(): PreferencesDao
fun notificationProjectionDao(): NotificationProjectionDao

// PreferencesDao
suspend fun ensureUser(ownerUid: String): PreferenceWriteResult
suspend fun readSnapshot(ownerUid: String): PreferenceSnapshot?
suspend fun initializeCollectionOff(ownerUid: String): PreferenceWriteResult
suspend fun setCollectionRequested(ownerUid: String, expectedControlRevision: Long, requested: Boolean): PreferenceWriteResult
suspend fun setSelectedPackages(ownerUid: String, expectedControlRevision: Long, packages: Set<String>): PreferenceWriteResult
suspend fun setAppImportance(ownerUid: String, packageName: String, importance: AppImportance): PreferenceWriteResult
suspend fun setScoring(ownerUid: String, settings: ScoringSettings): PreferenceWriteResult
```

위 진입 메서드는 각각 Room 트랜잭션으로 감싼다. 식별자가 빈 쓰기는 InvalidInput, 부모가 필요한 정상 입력의 쓰기에서 부모가 없으면 NotFound다. readSnapshot은 빈 UID를 IllegalArgumentException으로 거부하고 정상 UID의 부모 없음만 null로 반환한다. 읽기·변환 오류를 null로 바꾸지 않는다. 버전 증가가 Long 범위를 넘으면 예외를 전파하고 변경을 커밋하지 않는다.

| 연산 | 입력·원자 동작 | 변경·버전 기준 |
| --- | --- | --- |
| ensureUser | UID 검증 후 부모가 없을 때만 OFF·버전 0·세 점수 NULL 생성 | 기존 부모·자식·점수·버전 유지. REPLACE 사용 금지 |
| readSnapshot | UID의 부모·세 점수·선택·중요도를 한 스냅샷으로 읽음 | 쓰기·초기화 없음. 미저장과 부모 없음/손상을 구분 |
| initializeCollectionOff | 부모 준비와 `collection_requested=false`를 같은 트랜잭션에서 처리 | ON→OFF일 때만 control_revision+1. 이미 OFF이면 그대로. 규칙·앱 선택·중요도·키워드·기록 유지 |
| setCollectionRequested | UID·expectedControlRevision·요청값. 현재 버전 확인 후 요청 열과 제어 버전만 저장 | 실제 제어 변경 시 +1. ON은 선택 앱이 존재해야 함. 권한·연결·현재 의사의 유효성은 T-06에서 검사 |
| setSelectedPackages | UID·expectedControlRevision·새 패키지 집합. app_preferences의 선택만 갱신하고 캐시·별도 중요도 보존 | 선택 집합/수집 의사의 실제 변경 시 control_revision+1. 마지막 해제 시 OFF를 같은 트랜잭션에 포함. rules_revision 유지 |
| setAppImportance | UID·패키지·중요도. app_importance 행 저장/삭제와 부모 rules_revision을 같은 트랜잭션에서 변경 | LOW/HIGH는 저장, NORMAL은 중요도 행만 삭제. 실제 유효값 변경 시 rules_revision+1. 선택·수집 의사·control_revision 유지 |
| setScoring | UID·유효 ScoringSettings. 세 points 열과 부모 rules_revision을 같은 트랜잭션에서 변경 | 범위·5점 단위 검증. 저장 전 유효값(모두 NULL이면 DEFAULT)과 다를 때만 rules_revision+1. 다른 규칙·선택·제어 보존 |

선택 저장에 행이 필요하면 준비된 부모 아래 app_preferences만 생성한다. 중요도 저장은 app_importance만 사용하며 두 테이블의 행 존재를 서로 요구하지 않는다. 부모가 없으면 `NotFound`다. 유효값이 이미 같으면 행을 만들거나 버전을 올릴 필요가 없다.

선택 해제는 기존 행의 `collection_enabled=false` 갱신이다. 목록 조회에서 보이지 않는 앱의 행이나 중요도를 자동 삭제하지 않는다. 표시명 캐시만 바뀌는 경우 rules_revision을 올리지 않는다. 중요도 NORMAL의 대상 행 삭제 외에 범용 앱 설정 삭제 API를 추가하지 않는다.

점수의 NULL 묶음을 명시적 DEFAULT로 저장해도 유효값은 같으므로 규칙 버전은 유지한다. 다른 점수로 변경·기본 복원할 때는 세 값을 함께 저장하고 실제 유효값이 바뀐 경우 한 번만 증가시킨다. 기본 복원도 내부 setScoring을 사용하며 다른 규칙을 초기화하지 않는다.

### 스냅샷과 반환 형태

[PreferenceModels.kt](../../../app/src/main/java/com/team8/notificationinsight/data/local/dao/PreferenceModels.kt)의 내부 타입을 사용한다.

| 스냅샷 필드 | 타입·해석 |
| --- | --- |
| user | UserPreferencesEntity. ownerUid·수집 요청·제어/규칙 버전·nullable 점수 원값 |
| applications | List<AppPreferencesEntity>. package_name 순서의 선택/미선택 행과 표시명 캐시 |
| appImportance | Map<String, AppImportance>. 저장된 LOW/HIGH만 포함. 정상 맵에 없는 앱은 NORMAL |
| storedScoring | ScoringSettings?. 준비된 부모의 세 열이 모두 NULL일 때만 null |
| selectedPackages | applications에서 collectionEnabled가 참인 패키지 집합 |
| effectiveScoring | 정상 미저장만 ScoringSettings.DEFAULT(40/20/5)로 해석한 값 |

snapshot은 부모·앱 선택·중요도를 같은 읽기 트랜잭션에서 고정한다. 점수 일부 NULL·범위/5점 단위 위반·음수 저장 버전·app_importance의 NORMAL 행은 PreferencesDataException(DATA_INVALID)이다. 알려지지 않은 enum 식별자는 DbEnumConversionException(DATA_INVALID)이다. 두 오류의 메시지에 원래 저장값을 넣지 않는다.

NULL 묶음을 처음 명시적 DEFAULT로 저장하면 실제 열 표현이 바뀌므로 Applied를 반환하되 rulesRevision은 유지한다. 이미 같은 명시값이면 Unchanged다. 반환 snapshot의 user에 커밋 대상 버전이 포함되고 Conflict에는 actualControlRevision이 포함된다. 정상 반환은 해당 Room 트랜잭션의 커밋 이후에 호출자에게 전달된다.

## 세 Store 연결 계약

다음은 후속 Room 어댑터의 연결 기준이다. T-04에서 어댑터·공개 Repository·화면 주입을 구현하지 않는다.

| 공개 저장 경계 | T-04가 제공할 기반 | 후속 연결 |
| --- | --- | --- |
| ScoringSettingsStore.observe(ownerUid) / write(ownerUid, settings) | nullable points 열·UID별 설정 읽기·setScoring | 양승훈: Room 관측 쿼리·미저장 null·커밋 완료/예외 매핑. 공개 ScoringSettingsRepository는 기존 observeScoring/setScoring 유지 |
| AppImportanceStore.observe(ownerUid) / write(ownerUid, packageName, importance) | 별도 중요도 테이블·UID별 읽기·setAppImportance | 양승훈: 저장된 앱만 맵으로 공개, NORMAL은 해당 중요도 행 삭제. 기존 AppImportanceSettings에 주입 |
| KeywordStore.observe(ownerUid) / insert(rule) / update(rule) / delete(ownerUid, keywordId) | keyword_rules·UNIQUE·부모 rules_revision | 양승훈: Keyword DAO/어댑터 구현. 키워드 변경과 규칙 버전 원자성, 대상 없음 false, 기존 LocalRuleRepository에 주입 |

Store의 읽기 실패는 Flow 예외로 종료하고 미저장 null·빈 목록/맵으로 바꾸지 않는다. write는 커밋 후 반환하고 실패는 예외로 전달한다. KeywordStore.observe의 StoredKeywords는 정렬된 키워드와 부모 rules_revision을 같은 읽기 트랜잭션으로 고정한다. 관측은 키워드와 부모 규칙 버전 변경을 모두 반영해야 한다.

readSnapshot은 한 번 읽는 suspend 연산이며 관측 Flow를 제공하지 않는다. 후속 Room 어댑터는 필요한 테이블 변경을 관측하는 쿼리/갱신 경로를 추가해야 한다. 스냅샷을 한 번 읽어 고정 Flow로 감싸 관측으로 공개하지 않는다. ScoringSettingsStore에는 storedScoring을, AppImportanceStore에는 appImportance를 매핑하며 부모 없음은 미저장 null·빈 맵과 구분해 준비/읽기 오류로 전달한다. KeywordStore의 정렬된 키워드·rulesRevision 읽기와 원자 쓰기는 후속 Keyword DAO에서 제공한다.

공개 Repository의 명령 접수와 현재 인증 문맥 검사는 어댑터 밖의 통합 경계다. Store의 ownerUid만으로 이를 대체하지 않는다. 입력 검증·정규화·저장소 로직을 재사용하며 실제 쓰기 진입을 공통 조정기에 연결한다.

## 제어 버전과 충돌

1. 제어 연산은 트랜잭션에서 부모의 현재 버전과 기대 버전을 비교한다. 다른 버전이면 관련 앱 행도 변경하지 않고 `Conflict`를 반환한다.
2. 버전이 맞고 유효값이 같은 경우 `Unchanged`다. 값이 같아도 기대 버전이 낡았다면 `Conflict`가 우선한다.
3. 실제 제어 변경은 해당 필드·선택 변경과 버전 증가를 함께 커밋한다. 여러 앱 선택을 한 번 저장해도 한 연산의 버전 증가는 한 번이다.
4. 앱 중요도·점수 변경은 규칙 버전을 사용하므로 오래된 사용자 전체 행을 다시 저장하지 않는다.
5. 충돌을 무조건 재시도하지 않는다. T-06이 현재 contextId·최신 의사를 확인한 요청만 재조회·재시도한다.

`initializeCollectionOff`는 새 문맥 준비를 위한 별도 연산이다. T-06이 일반 제어 요청보다 앞서 조정하고 커밋 이후에도 현재 문맥을 확인한다. 같은 문맥 READY에서 재호출하지 않도록 하는 멱등성은 실행 계층의 책임이다.

## 내부 결과의 의미

| 결과 | 의미 |
| --- | --- |
| Applied | 저장값 변경을 커밋한 snapshot. 최초 명시적 DEFAULT 저장처럼 유효값이 같으면 버전은 유지할 수 있음 |
| Unchanged | 저장할 표현까지 같아 실제 쓰기 없음, 버전 변화 없음 |
| Conflict | 기대 제어 버전 불일치, 이 연산의 변경 없음 |
| NotFound | 필요한 사용자 부모 또는 정확한 조회 대상 없음 |
| InvalidInput | 식별자·버전·설정 조건 위반, 변경 없음 |
| StorageFailure | 저장/읽기 결과를 정상으로 공개할 수 없음. 커밋 여부가 불명확하면 확정 롤백이나 성공을 추정하지 않음 |

이 결과는 내부 의미이며 기존 공개 `CommandResult`·명령 티켓을 대체하지 않는다. Room 예외의 오류 변환은 트랜잭션 바깥의 저장 어댑터 경계에서 수행한다. 불명확한 실패는 최신 데이터를 확인하고 호출 계층이 재시도 여부를 정한다.

StorageFailure는 PreferenceWriteResult의 멤버가 아니다. SQL 실패·취소·손상·버전 증가 예외를 트랜잭션 안에서 정상 결과로 바꾸지 않고, 호출한 어댑터가 트랜잭션 종료 뒤 제어된 오류로 매핑한다. 취소는 그대로 전파한다.

## NotificationProjectionDao

단건 조회 시그니처는 `suspend fun findById(ownerUid: String, recordId: String): NotificationProjection?`이다. 빈 UID/ID는 IllegalArgumentException으로 거부한다. 해당 UID에 없으면 null이며 다른 UID의 같은 recordId를 반환하지 않는다.

반환 projection은 원본 열과 [공통 View 계산값](../data-model.md#읽기-전용-view)을 포함한다. 자동 판정 유효 flag는 [열별 조건표](../data-model.md#유효-자동-판정-조건)를 모두 만족할 때만 1이며, 수동 판정이 최종 값에 우선한다. 손상된 enum의 변환 오류를 정상 판정으로 바꾸지 않는다.

근거 TEXT의 유무 검사는 JSON 의미 검증이 아니다. T-12/T-19의 codec·목록·집계는 [공통 읽기 오류 기준](../data-model.md#json-검증과-후속-읽기-경계)에 연결한다. 손상을 발견한 읽기 요청은 데이터 오류로 처리하고 관련 집계를 정상 확정값으로 공개하지 않는다. 목록·검색·집계·날짜 경계의 구체 구현은 후속 저장소의 범위다.

T-04에는 제품 알림 INSERT/UPDATE/DELETE API가 없다. 스키마·View 검증용 쓰기 도우미는 androidTest fixture에만 둔다.

## 생성·스키마 경계

`DatabaseFactory.get(context)`는 applicationContext를 사용하는 프로세스 수명의 공유 DB를 반환한다. 개별 DAO·저장소·화면은 이를 닫지 않는다. 테스트는 `DatabaseFactory.testOwner(context, fileName)`으로 전용 소유자를 만들고 모든 사용 종료 후 close한다. 전용 이름은 `notification_insight_test_` 접두사와 `.db` 확장자를 사용하며 경로 구분자를 포함하지 않는다. 닫은 소유자에서 다시 획득할 수 없다.

DB 파일 이름은 notification_insight.db, 스키마 버전은 1이다. KSP 생성 JSON 경로는 [app/schemas/com.team8.notificationinsight.data.local.NotificationInsightDatabase/1.json](../../../app/schemas/com.team8.notificationinsight.data.local.NotificationInsightDatabase/1.json)이며 수동으로 작성하지 않는다. JSON은 공유 대상, 실제 DB·WAL·SHM과 개인 실행 결과는 Git 제외 대상이다. 파일 열기는 강제 OFF 준비·인증·수집 시작을 호출하지 않는다. 직접 인증에는 OFF 연산을 사용하고 기존 UID의 PROCESS_RESTORE는 설정 조회 결과를 T-06에 인계해 재개 보호·환경 조건을 검증한다.

## 실행·상태의 책임

Room 트랜잭션은 원자성을 제공한다. 콜백 FIFO·명령 접수·최신 중지·세션 상태·삭제 억제·분석 generation 경쟁을 대신 처리하지 않는다. 해당 조정은 T-06/T-08/T-09/T-12와 실제 규칙/점수 Repository 통합에 연결한다. DAO 단독 성공을 수집 시작이나 전체 기능 성공으로 공개하지 않는다.

T-12는 원래 AnalysisInput을 내부 applyAnalysis(input, output)에 전달해 당시 버전·앱 중요도·설정을 보존한다. 실제 단조 시각 측정·현재 활성 매핑·처리 방식 10종·같은 readAt의 집계는 후속 수집/리포트 연결이다. 이 실행 중 상태를 T-04의 새 영속 열이나 테이블로 만들지 않는다.
