# T-04 기술 선택

## Room과 코드 생성

- 결정: `androidx.room` 2.x의 runtime·compiler·testing과 Room Gradle 플러그인은 **2.8.5**, KSP 플러그인은 **2.3.12(KSP2)**를 고정 후보로 사용한다. 별도 `room-ktx`는 추가하지 않는다.
- 이유: Room 2.x 안정 버전과 API를 유지하고, 기존 AGP 내장 Kotlin 구성에 KSP를 연결한다. Room의 최소 SDK 23은 프로젝트의 minSdk 26을 충족한다. KSP 2.3.13에는 공식 동시 실행 회귀 안내가 있어 후보에서 제외한다.
- 대안: kapt·`org.jetbrains.kotlin.android` 추가, Room 3 전환, 기존 AGP/Gradle 일괄 업그레이드는 이 작업의 목적에 필요하지 않다.
- 적용 조건: 기존 AGP 9.3.2·Gradle 9.5.0·Gradle JDK 25·Compose compiler 2.2.10을 유지한 상태에서 실제 플러그인·코드 생성·컴파일 호환성을 검증한다. 최소 버전 조건만으로 이 조합의 호환성을 확정하지 않는다. 실패하면 원인을 확인하고 후보만 재검토한다.

근거: [Room 릴리스](https://developer.android.com/jetpack/androidx/releases/room), [AGP 내장 Kotlin](https://developer.android.com/build/migrate-to-built-in-kotlin), [KSP 2.3.12](https://github.com/google/ksp/releases/tag/2.3.12), [KSP 2.3.13 회귀 안내](https://github.com/google/ksp/releases/tag/2.3.13).

## DB 객체 공유

- 결정: applicationContext로 준비한 파일당 한 DB 인스턴스를 앱 범위에서 보관하고 같은 DB의 DAO를 주입한다. 최초 생성은 동시 호출에 안전해야 한다. UID 전환은 수집·조회 문맥을 교체하고 DB 객체는 유지한다.
- 이유: 파일 접근·관측·종료 책임을 한 소유자에 모으고, 계정별 데이터 분리는 기존 UID 조건으로 유지한다. 제품 인스턴스는 프로세스 수명 동안 유지하며 테스트는 별도 소유자와 DB를 사용한다.
- 대안: 저장소마다 DB 생성, Activity Context 보관, 화면·계정 단위의 공유 DB close는 사용하지 않는다. 추가 DI 프레임워크나 다중 프로세스 구성을 도입하지 않는다.

근거: [Room 인스턴스 안내](https://developer.android.com/training/data-storage/room), [소유와 수명 계약](./data-model.md#db-객체의-소유와-수명).

## 스키마 내보내기와 보존

- 결정: `androidx.room` Gradle 플러그인의 `schemaDirectory`를 앱 모듈의 `schemas`로 지정하고 DB의 `exportSchema=true`를 사용한다. DB 이름은 `notification_insight.db`, 최초 버전은 1이다.
- 이유: 생성 스키마 JSON을 팀 공유 대상으로 보존하고 이후 migration의 입력으로 사용한다. 실제 JSON의 variant 하위 경로는 플러그인 생성 결과로 확인한다.
- 대안: JSON 수동 작성, 스키마 내보내기 비활성화, `fallbackToDestructiveMigration*` 사용은 배제한다. `fallbackToDestructiveMigration(false)`도 파괴적 migration을 활성화하므로 사용하지 않는다.
- 후속 기준: 버전 변경 시 명시적 Migration 또는 검증된 AutoMigration과 데이터 보존 검증을 추가한다. 최초 버전에 가짜 업그레이드 경로를 만들지 않는다.

근거: [Room Gradle 플러그인](https://developer.android.com/jetpack/androidx/releases/room#use-room-gradle-plugin), [Room 2.x Builder API](https://developer.android.com/reference/androidx/room/RoomDatabase.Builder).

## Entity·View와 검증 경계

- 결정: 영속 테이블은 기준 설계의 5개로 한정한다. app_importance는 수집 선택과 분리한다. FK는 UID 부모에 RESTRICT/NO ACTION을 적용하고 공통 계산은 읽기 전용 `notification_projection` View에 둔다.
- 이유: 목록·보관함·통계가 같은 판정과 반응 계산을 사용해야 한다. 보관함 복사 테이블이나 통계 캐시는 필요하지 않다. View 자체가 UID 격리를 보장하지 않으므로 DAO의 UID 조건을 별도로 강제한다.
- 대안: 기능별 중복 테이블·중복 판정 SQL, CASCADE 삭제, View 쓰기 API는 사용하지 않는다.
- 검증 경계: PK/FK/UNIQUE/NOT NULL은 실제 DB 제약으로 둔다. 점수·버전·상태 연동·JSON 형식은 저장 경계에서 검증한다. Entity 선언만으로 모든 CHECK가 생성된다고 가정하지 않는다. 설정 검증은 T-04, 키워드·알림·분석 쓰기 검증은 각 후속 저장 경계가 담당한다.

근거: [DatabaseView API](https://developer.android.com/reference/androidx/room/DatabaseView), [ForeignKey API](https://developer.android.com/reference/androidx/room/ForeignKey), [기준 DB 설계](../../docs/NotificationInsight-database-design.md).

## 설정 원자성과 실행 순서

- 결정: 하나의 내부 `PreferencesDao`에서 사용자·수집 선택·앱 중요도·세 점수의 트랜잭션을 조정한다. 수집 요청·선택은 기대 `control_revision`으로 조건부 갱신하고, 앱 중요도 행과 점수 묶음의 변경은 각각 `rules_revision` 증가와 함께 커밋한다.
- 이유: 전체 행 덮어쓰기와 선택/중요도 간 손실을 피하면서 마지막 선택 해제와 OFF를 원자화한다. 충돌은 호출자에게 반환하고 DAO 안에서 최신 의사를 추정해 재시도하지 않는다.
- 대안: 범용 REPLACE/upsert, UI가 두 DAO를 따로 저장하는 방식, Room 트랜잭션을 명령 FIFO 보장으로 간주하는 방식은 사용하지 않는다.
- 인계: 최신 요청 판정·큐·문맥 검증·즉시 중지는 T-06/T-09와 규칙/점수 저장소의 실제 통합이 담당한다. DB 열기와 조회는 OFF 초기화를 실행하지 않는다.

근거: [기준 DB 설계 7~8절](../../docs/NotificationInsight-database-design.md#7-쓰기와-트랜잭션).

## 팀원 저장 경계와 연결 범위

- 결정: ScoringSettingsRepository.observeScoring/setScoring, RuleRepository, 세 Store의 공개 형식은 기준 인터페이스를 사용한다. 점수 열은 keyword_points·app_points·category_points이며 모두 NULL만 미저장이다. 중요도 NORMAL은 app_importance 행 삭제다.
- 이유: 화면·저장소의 공개 호출을 유지하면서 DB 어댑터에서 UID별 저장·오류·규칙 버전 원자성을 제공할 수 있다. NULL 묶음에서 DEFAULT를 저장하는 경우도 유효값 비교로 버전을 결정한다. 부분 NULL·읽기 실패는 기본값으로 숨기지 않는다.
- 대안: 기존 공개 API를 재설계하거나 앱 선택 행에 중요도를 함께 저장하는 방식은 채택하지 않는다.
- 경계: T-04는 설정 DAO와 세 Store 매핑을 제공한다. Room Keyword DAO·세 Store 어댑터·주입은 양승훈의 후속 통합이다. KeywordStore의 키워드와 부모 규칙 버전은 같은 읽기 트랜잭션으로 반환한다. 분석 입력은 화면 Flow를 합성하지 않고 T-12의 원자 읽기로 구성한다.

근거: [DB 설정 테이블](../../docs/NotificationInsight-database-design.md#4-테이블-설계), [Store 계약](../../docs/NotificationInsight-interface-design.md#84-room-저장-어댑터).

## 평가 로직 교체 경계

- 결정: Entity는 자동 결과를 nullable 열로 보존하고, 분석 근거는 nullable JSON TEXT로 저장한다. T-04에서 점수식·키워드 매칭·근거 DTO 변환을 구현하지 않는다.
- 이유: 평가 로직은 `ImportanceAnalyzer` 경계에서 변경할 수 있어야 한다. SCORED는 0~100 점수, AD_LABEL은 NULL 점수·NORMAL이며 모두 원래 입력 앱 중요도를 보존한다. 자동 결과 전체가 없는 상태와 점수 없는 정상 광고 완료를 구분한다.
- 대안: 현재 점수식에 종속된 Entity, 자동 결과 없음에 대한 0점/일반 기본값, JSON을 여러 신규 테이블로 분해하는 방식은 사용하지 않는다.
- 변경 기준: 알고리즘만 바뀌면 알고리즘 버전·결과 매핑을 조정한다. 결과 필드·값 범위·근거 구조가 달라지면 View·codec·스키마/migration 영향도 함께 검토한다. JSON은 단일 AnalysisReasons(formatVersion=2)를 따르며 의미 검증과 원래 AnalysisInput을 받는 결과 저장은 T-12에 둔다.

제거 경과시간은 removal_elapsed_ms 하나로 클릭·사용자 삭제·기타 제거에 공통 적용한다. 처리 방식 10종·현재 활성 상태는 조회 시 계산하며 새 영속 상태 테이블·열로 만들지 않는다. 실제 단조 시각 측정과 활성 조회는 후속 수집/리포트 연결의 책임이다.

근거: [연결 인터페이스](../../docs/NotificationInsight-interface-design.md), [DB 설계 4.5절](../../docs/NotificationInsight-database-design.md#45-notification_records-자동-분석과-사용자-판정).

## 검증 방식

- 결정: Android instrumentation의 in-memory Room과 합성 fixture로 DAO·FK·View를 검증한다. AndroidX Test core/runner는 **1.7.0**, ext.junit은 **1.3.0**, room-testing은 Room과 같은 **2.8.5**를 사용한다. Espresso는 추가하지 않는다.
- 이유: 실제 Android SQLite에서 제약과 View SQL을 확인하고 UI 자동 조작 없이 재현할 수 있다. DB별 테스트 종료 시 close한다.
- 대안: 일반 JVM 테스트만으로 Android SQLite 동작을 확정하거나, 실제 개인 알림으로 fixture를 만드는 방식은 사용하지 않는다.
- 보완: factory의 파일 이름·재개방 시 보존은 앱의 테스트 전용 임시 파일 DB로 확인한다. migration 데이터 보존은 실제 다음 버전이 생길 때 MigrationTestHelper로 검증한다. in-memory 검증을 실제 백업·기기 이전 검증으로 간주하지 않는다.

근거: [Room DB 테스트](https://developer.android.com/training/data-storage/room/testing-db), [AndroidX Test 안정 버전](https://developer.android.com/jetpack/androidx/releases/test), [MigrationTestHelper API](https://developer.android.com/reference/androidx/room/testing/MigrationTestHelper).
