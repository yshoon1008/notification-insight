# T-04 Room 기반 구축 작업 목록

**기준일:** 2026-11-20

**입력:** [요구 범위](./spec.md), [구현 계획](./plan.md), [데이터 모델](./data-model.md), [저장 계약](./contracts/persistence.md), [기술 선택](./research.md), [검증 절차](./quickstart.md)

이 문서는 작업 정의·의존성·완료 조건이다. 개인 진행·실행 결과는 Git에서 제외되는 `.local/`에 기록하고 공유 체크 상태는 변경하지 않는다. T001~T031은 이 문서의 세부 작업 ID이며 팀 작업 T-04 등과 구분한다. 구현은 사용자가 지정한 작업 ID 또는 M 단위까지만 진행한다.

## 시나리오와 요구사항 연결

기존 spec.md의 R1~R8을 다음 두 구현 시나리오로 묶는다. 두 시나리오는 모두 필수(P1)이며 우선순위가 선택 기능을 뜻하지 않는다.

| 시나리오 | 목표 | 요구 근거 | 독립 검증 |
| --- | --- | --- | --- |
| US1 · P1 | 후속 기능이 같은 저장 구조와 판정 기준으로 기록을 조회한다. | R1·R2·R5·R6·R7 | 합성 DB의 5개 테이블·View·UID 단건 조회·스키마를 확인한다. 인증·수집·설정 쓰기 없이 검증한다. |
| US2 · P1 | 사용자 설정을 UID별로 분리해 원자적으로 저장한다. | R3·R4·R7·R8 | 합성 DB에서 준비·OFF·선택·중요도·점수·버전을 확인한다. 실제 인증·수집·공개 Repository 없이 검증한다. |

US2는 US1의 DB 등록·생성 경계를 사용한다. 각 시나리오의 기능 수용 기준은 따로 검증하며, 공통 기반인 M1/M2는 두 시나리오보다 먼저 준비한다.

## 작업 표기와 공통 제약

- 모든 경로는 저장소 루트 기준이다. Kotlin 기준 패키지는 `com.team8.notificationinsight`다.
- `[P]`는 선행 조건 완료 후 서로 다른 파일을 작성할 수 있다는 뜻이다. Gradle·KSP·기기 검증은 같은 작업 폴더에서 동시에 실행하지 않는다.
- 테스트 작업은 spec.md R7이 요구하는 저장 경계 검증이다. 테스트 정의를 기능 구현보다 먼저 작성하고, 전체 실행은 DB·DAO가 등록된 검증 작업에서 수행한다. 타입/환경 미준비와 동작 실패를 구분한다.
- 모든 Entity에 [DB 설계 3~5절](../../docs/NotificationInsight-database-design.md#3-공통-형식과-제약)의 정확한 열·NULL·SQL 기본값·PK/FK/인덱스를 적용한다. 선언만으로 범위·상태 CHECK가 생성된다고 가정하지 않는다.
- 사용자 UI·공개 Repository·분석기·샘플 주입·실제 수집·코덱·세 Store 어댑터는 후속 연결 범위다. 이 목록에는 해당 구현을 넣지 않는다.

## Phase 1 · M1: 의존성·코드 생성 설정

**목표:** 기존 앱 빌드를 유지하며 Room 코드 생성과 instrumentation 검증의 입력을 준비한다.

- [ ] T001 `gradle/libs.versions.toml`에 기존 계획의 고정 후보 Room runtime/compiler/testing·Room 플러그인 2.8.5, KSP2 2.3.12, AndroidX Test core/runner 1.7.0·ext.junit 1.3.0을 등록한다. 기존 AGP/Gradle/Kotlin 계열 버전은 보존하고 Room ktx·kapt는 추가하지 않는다.
- [ ] T002 `build.gradle.kts`에 카탈로그의 Room·KSP 플러그인을 apply false로 연결하고 기존 플러그인 선언을 보존한다. 의존: T001.
- [ ] T003 `app/build.gradle.kts`에 Room·KSP 적용, runtime/testing/compiler 의존성, AndroidJUnitRunner, `app/schemas/`의 schemaDirectory와 androidTest assets를 연결한다. Entity가 없는 상태에서 빈 DB·가짜 스키마를 만들지 않는다. 의존: T002.
- [ ] T004 `app/build.gradle.kts` 기준 `:app:assembleDebug`로 플러그인·의존성 해석과 기존 앱 컴파일을 확인한다. 실패 원인을 확인하고 후보만 재검토하며 AGP·Gradle·JDK를 일괄 업그레이드하지 않는다. DB 생성 구현체·스키마 완료 확인은 T018에 둔다. 의존: T003.

**중단 지점:** M1 요청이면 T004까지 확인하고 다음 구현 요청을 기다린다.

## Phase 2 · M2: 공통 Entity·저장 타입

**목표:** 두 시나리오가 공유할 5개 Entity와 명시적 저장 변환을 준비한다. 선행: T004.

- [ ] T005 `app/src/main/java/com/team8/notificationinsight/data/local/converter/DbEnumConverters.kt`에 필요한 enum의 TEXT 변환과 DB 내부 SCORED/AD_LABEL 식별값 검증을 정의한다. 제약: “ordinal 저장이나 알 수 없는 식별자의 기본값 대체를 허용하지 않는다.” “변환 실패는 데이터 오류로 전달한다.” UID·ID·패키지는 String, 시각·버전/generation은 Long, 제거 시간은 nullable Long, Boolean은 0/1, 점수 세 열은 nullable Int를 사용한다. 공개 core 타입은 변경하지 않는다.
- [ ] T006 [P] `app/src/main/java/com/team8/notificationinsight/data/local/entity/UserPreferencesEntity.kt`에 PK `owner_uid`, “`collection_requested=false`, `control_revision=0`, `rules_revision=0`, nullable `keyword_points`·`app_points`·`category_points`”를 연결한다. 제약: “모두 NULL만 미저장. 기존 행을 덮어쓰지 않음”. 식별자 빈 값·음수 버전은 저장 경계에서 거부한다. 의존: T005.
- [ ] T007 [P] `app/src/main/java/com/team8/notificationinsight/data/local/entity/AppPreferencesEntity.kt`에 PK `(owner_uid, package_name)`·UID FK와 “`collection_enabled=false`, nullable `app_label_cache`”를 연결한다. 제약: “수집 선택만 관리하며 선택 해제는 행 삭제가 아님”. importance 열을 함께 넣지 않는다. 의존: T005.
- [ ] T008 [P] `app/src/main/java/com/team8/notificationinsight/data/local/entity/AppImportanceEntity.kt`에 PK `(owner_uid, package_name)`·UID FK와 “`importance=LOW/HIGH`”를 연결한다. 제약: “정상 행 없음은 NORMAL, NORMAL 초기화는 이 행만 삭제. 수집 선택과 독립”. 선택 테이블과 패키지 FK를 만들지 않는다. 의존: T005.
- [ ] T009 [P] `app/src/main/java/com/team8/notificationinsight/data/local/entity/KeywordRuleEntity.kt`에 PK `(owner_uid, keyword_id)`·UID FK·UNIQUE `(owner_uid, normalized_phrase)`와 phrase/normalized_phrase/direction/enabled를 연결한다. 제약: “중복 기준은 활성 여부·방향과 무관.” 기본 INCREASE·enabled=1과 빈 문구 금지 기준을 보존하되 정규화·Keyword DAO·CRUD는 후속 연결에 둔다. 의존: T005.
- [ ] T010 [P] `app/src/main/java/com/team8/notificationinsight/data/local/entity/NotificationRecordEntity.kt`에 데이터 모델의 출처·내용·분석·사용자 판정·제거 관측 열을 등록한다. 제약: “`content_version`은 1 이상.” “고정 식별값과 0 이상 세대.” 자동 결과는 “전부 nullable. 내부 방식 SCORED는 0~100 점수, AD_LABEL은 점수 NULL·NORMAL. 완료 시 입력 앱 중요도는 두 방식 모두 필수”. user_importance는 nullable IMPORTANT/NORMAL, 미제공 제목/본문·category·근거는 NULL, 제거 시각/사유는 함께 NULL 또는 함께 저장한다. 시스템 키는 UNIQUE가 아니며 기록 인덱스 `(owner_uid, first_observed_at, record_id)`·`(owner_uid, package_name, first_observed_at, record_id)`와 모든 UID FK의 ON DELETE RESTRICT/ON UPDATE NO ACTION을 적용한다. 제거 시간은 “NULL은 시간 모름이며 epoch 차로 추정하지 않음”. 의존: T005.

**중단 지점:** M2는 변환과 5개 Entity까지다. KSP의 전체 DB 등록·출력은 M3에서 확인한다.

## Phase 3 · M3: US1 저장 구조·공통 조회 (P1)

**목표:** 같은 원본 행의 판정·반응을 UID 범위로 조회하고 최초 스키마를 생성한다. 선행: T006~T010 전체.

**독립 검증:** 5개 테이블과 View의 스키마, 복합 키/FK/UNIQUE, 다른 UID의 같은 ID 격리, 정상 광고의 NULL 점수·수동 우선·제거 반응을 합성 in-memory Room으로 확인한다. 실제 개인 알림은 사용하지 않는다.

### 검증 정의

- [ ] T011 [US1] `app/src/androidTest/java/com/team8/notificationinsight/data/local/fixture/DatabaseFixtures.kt`에 합성 UID·5종 Entity·SCORED/AD_LABEL/미완료 기록과 테스트 전용 바인딩 쓰기 도우미를 작성한다. 원본 알림 쓰기는 fixture 안의 테스트 DB에 한정하고 제품 DAO의 INSERT/UPDATE/DELETE를 추가하지 않는다.
- [ ] T012 [P] [US1] `app/src/androidTest/java/com/team8/notificationinsight/data/local/DatabaseSchemaTest.kt`에 UID별 복합 키·orphan 거부·부모 RESTRICT·동일 UID 정규화 문구 UNIQUE·다른 UID 동일 문구 허용·동일 시스템 키의 별도 기록 허용을 검증하는 테스트를 작성한다. 테스트별 DB 소유/종료와 스키마 비교 기준을 포함한다. 의존: T011. 실행은 T018.
- [ ] T013 [P] [US1] `app/src/androidTest/java/com/team8/notificationinsight/data/local/NotificationProjectionTest.kt`에 수동 판정 우선·제외 유형 수동 중요·SCORED의 NULL/-1/0/100/101·AD_LABEL의 NULL/NORMAL과 잘못된 조합·대기/실패/낡은 버전·다른 규칙 버전·제거 4범주와 시간 NULL/0/유효값 테스트를 작성한다. 사유와 관계없이 시간 flag를 적용하고 flag 자체는 NULL이 아님을 확인한다. 의존: T011. 실행은 T018.

### 구현과 확인

- [ ] T014 [US1] `app/src/main/java/com/team8/notificationinsight/data/local/view/NotificationProjection.kt`에 원본 열과 is_excluded/has_valid_auto_analysis/effective_importance/reaction_state/has_valid_removal_elapsed의 읽기 전용 View를 정의한다. 유효 조건: “`is_group_summary=0`이며 `is_ongoing=0`”, “`analysis_status=COMPLETED`”, “`content_version>=1`, `analysis_content_version`이 NULL이 아니며 현재 `content_version`과 같음”, “SCORED는 0~100 점수와 IMPORTANT/NORMAL/REVIEW, AD_LABEL은 NULL 점수와 NORMAL. 다른 조합은 무효”, “`analysis_app_importance`가 LOW·NORMAL·HIGH 중 하나”, “`analysis_rules_revision`이 NULL이 아니며 0 이상”, “`analysis_algorithm_version`이 NULL이 아니며 `length(trim(analysis_algorithm_version))>0`”, “`analysis_reason_json`이 NULL이 아니며 `length(trim(analysis_reason_json))>0`”, “`analysis_error_code IS NULL`”. NULL 조건의 결과는 0, 수동 판정은 우선 적용하고 현재 규칙 일치·점수 재판정·JSON 함수를 추가하지 않는다. 의존: T012·T013의 검증 정의.
- [ ] T015 [US1] `app/src/main/java/com/team8/notificationinsight/data/local/dao/NotificationProjectionDao.kt`에 `(ownerUid, recordId)` 조건의 읽기 전용 단건 조회를 정의한다. 대상 없음은 nullable 결과로 구분하며 UID 없는 조회·목록/집계·쓰기·OFF 초기화를 넣지 않는다. 의존: T014.
- [ ] T016 [US1] `app/src/main/java/com/team8/notificationinsight/data/local/NotificationInsightDatabase.kt`에 “version 1·이름·5개 Entity·View”와 exportSchema=true·변환기·최소 읽기 DAO를 등록한다. 기본 설정 DAO 등록은 T024에서 추가하고 파일 열기 부작용으로 인증·수집·전체 UID OFF를 실행하지 않는다. 의존: T015.
- [ ] T017 [US1] `app/src/main/java/com/team8/notificationinsight/data/local/DatabaseFactory.kt`에 applicationContext를 사용하는 앱 범위 생성 소유자를 정의한다. 제약: “반복·동시 획득은 같은 인스턴스를 반환하며, 저장소마다 별도 DB를 만들지 않는다.” 제품 공유 인스턴스와 테스트 전용 소유자를 분리하고 UID 전환/화면 종료에서 close·파일 삭제를 하지 않는다. allowMainThreadQueries·파괴적 migration·샘플 주입 변경을 넣지 않는다. 의존: T016.
- [ ] T018 [US1] `app/schemas/`의 실제 생성 경로에서 version 1 JSON을 확인하고 `app/src/androidTest/java/com/team8/notificationinsight/data/local/DatabaseSchemaTest.kt`·`app/src/androidTest/java/com/team8/notificationinsight/data/local/NotificationProjectionTest.kt`를 실행한다. quickstart의 KSP/컴파일·androidTest 빌드를 먼저 확인한 뒤 생성 스키마를 DB 설계와 대조한다. 제품 테이블은 5개이며 Room 내부 메타데이터는 제외한다. 스키마 JSON을 수동 생성하지 않는다. 의존: T017.

**US1 수용 기준:** R1/R2/R5/R6과 R7의 해당 경계를 확인한다. 설정 DAO·실제 수집·JSON 의미 검증의 완료로 확대하지 않는다.

## Phase 4 · M4: US2 사용자 설정 원자 저장 (P1)

**목표:** 준비된 UID의 설정을 독립 갱신하고 OFF·선택·규칙 버전의 원자성을 제공한다. 선행: T018.

**착수 조건:** T018 완료와 함께 [팀원 공통 계약](../../docs/NotificationInsight-interface-design.md#12-공개-계약과-통합-경계)이 작업 기반에 반영되어 있어야 한다. `app/src/main/java/com/team8/notificationinsight/core/model/Rules.kt`의 ScoringSettings가 keywordPoints/appPoints/categoryPoints와 DEFAULT(40/20/5)를 제공하는지 확인하고 T019부터 진행한다. 기존 팀원 타입을 사용하며 같은 역할의 타입을 별도로 만들지 않는다. 공통 계약 반영은 통합 범위이며 M1의 선행 조건으로 확대하지 않는다.

**독립 검증:** 합성 UID A/B에서 기본 생성·읽기·OFF 초기화·선택·중요도·점수·제어 충돌을 검증한다. 공개 SessionController/Repository와 실제 수집은 연결하지 않는다.

### 검증 정의

- [ ] T019 [US2] `app/src/androidTest/java/com/team8/notificationinsight/data/local/PreferencesDaoTest.kt`에 기존 사용자 재준비의 데이터 보존, 부모 없음/정상 미설정/오류 구분, OFF 초기화, 마지막 선택 해제, 버전 충돌·동일값, NORMAL 초기화의 선택 보존, 점수 NULL/부분 NULL/DEFAULT/범위·5점 단위/복원 테스트를 작성한다. 해당 입력을 받는 쓰기 연산별로 빈 ownerUid·빈 packageName(선택 집합의 빈 항목 포함)·음수 expectedControlRevision을 전달하면 InvalidInput으로 거절되는지 확인한다. 입력 거절 시 부모/자식 행을 생성·수정·삭제하지 않고 control_revision·rules_revision을 포함한 기존 데이터와 버전을 유지해야 한다. 유효 입력에서는 expectedControlRevision 불일치가 동일값보다 우선함과 다른 UID 보존을 포함한다. 의존: T011의 fixture 재사용. 실행은 T025.

### 구현과 확인

- [ ] T020 [US2] `app/src/main/java/com/team8/notificationinsight/data/local/dao/PreferenceModels.kt`에 부모·선택·중요도·nullable 점수/버전의 내부 snapshot과 저장 계약의 Applied/Unchanged/Conflict/NotFound/InvalidInput 결과를 정의한다. StorageFailure는 트랜잭션 밖의 오류 변환 경계로 유지하고 원시 SQL/예외 메시지를 공개하지 않는다. 공개 CommandResult·티켓·core 모델은 대체하지 않는다. 의존: T019의 계약 정의.
- [ ] T021 [US2] `app/src/main/java/com/team8/notificationinsight/data/local/dao/PreferencesDao.kt`에 ensureUser/readSnapshot/initializeCollectionOff를 구현한다. 부모 생성은 OFF·버전 0·세 점수 NULL이며 기존 행 REPLACE를 하지 않는다. 부모/선택/중요도의 여러 SELECT는 같은 읽기 트랜잭션으로 묶고 부분 NULL/손상은 오류로 구분한다. OFF 초기화는 부모 준비와 함께 커밋하며 ON→OFF만 control_revision+1, 다른 데이터 보존·일반 열기/조회 부작용 없음으로 구현한다. 의존: T020.
- [ ] T022 [US2] `app/src/main/java/com/team8/notificationinsight/data/local/dao/PreferencesDao.kt`에 setCollectionRequested/setSelectedPackages를 추가한다. UID·expectedControlRevision을 트랜잭션에서 확인하고 선택 변경·마지막 선택 해제의 OFF·control_revision을 한 번에 커밋한다. 낡은 버전은 효과 없는 Conflict, 유효 동일값은 Unchanged, ON은 선택 앱이 있어야 한다. 별도 중요도·점수·캐시·rules_revision을 보존하고 DAO 내부에서 최신 명령을 추정해 재시도하지 않는다. 의존: T021.
- [ ] T023 [US2] `app/src/main/java/com/team8/notificationinsight/data/local/dao/PreferencesDao.kt`에 setAppImportance/setScoring을 추가한다. LOW/HIGH 저장·NORMAL의 중요도 행만 삭제, 세 점수 묶음 저장과 실제 유효값 변경 시 rules_revision 증가를 원자화한다. 제약: “keyword/app 점수는 0~50·category는 0~20의 5점 단위로 검증한다.” “부분 NULL·손상·조회 실패는 데이터/읽기 오류다.” “저장 전후 유효값이 같으면 rules_revision을 늘리지 않는다.” NULL 묶음→명시적 40/20/5도 같은 유효값이며 선택·수집 의사·control_revision·키워드는 보존한다. 의존: T022.
- [ ] T024 [US2] `app/src/main/java/com/team8/notificationinsight/data/local/NotificationInsightDatabase.kt`에 PreferencesDao 접근자를 등록하고 같은 DB의 DAO를 제공한다. 사용자별 DB 생성·공유 DB close·실제 AppContainer/세 Store 주입·제품 기록 쓰기 API를 추가하지 않는다. 의존: T023.
- [ ] T025 [US2] `app/src/androidTest/java/com/team8/notificationinsight/data/local/PreferencesDaoTest.kt`를 실행하고 DAO 코드 생성·트랜잭션 결과·입력 거절/동일값/충돌/오류·UID 분리가 계약과 일치하는지 확인한다. T019의 잘못된 입력은 InvalidInput과 데이터/버전 무변경을 함께 만족해야 한다. 점수 3열과 revision의 한쪽 저장, 중요도 초기화의 선택 손실, OFF 초기화의 규칙/기록 손실이 없어야 한다. 의존: T024.

**US2 수용 기준:** R3/R4와 R7의 저장 경계를 확인한다. R8의 실제 Store 어댑터·현재 contextId·접수 큐·공개 저장소 주입은 후속 통합이다.

## Phase 5 · M5: 보존·실패 경계·인계

**목표:** 두 시나리오의 남은 경계와 실제 스키마를 확인하고 후속 연결 규격을 고정한다. 선행: T025.

- [ ] T026 [P] `app/src/androidTest/java/com/team8/notificationinsight/data/local/DatabaseSchemaTest.kt`에 테스트 전용 소유자의 반복/동시 획득·소유자 종료·임시 파일 DB 재개방 검증을 보완한다. 같은 DB 공유, 다른 UID 설정/점수/기록 보존, 파일 열기만으로 OFF/초기화/수집 시작 없음, 테스트 파일 정리를 확인한다. 실제 사용자 DB는 열거나 삭제하지 않는다.
- [ ] T027 [P] `app/src/androidTest/java/com/team8/notificationinsight/data/local/PreferencesDaoTest.kt`에 동시 제어 충돌과 선택/OFF·중요도/revision·세 점수/revision 중간 실패의 롤백 검증을 보완한다. 실패 장치는 테스트 DB의 제약/트리거 등으로 한정하고 제품 DAO에 테스트 분기·원문 로그를 추가하지 않는다. 불명확한 커밋을 성공·확정 롤백으로 가정하는 재전송을 넣지 않는다.
- [ ] T028 [P] `app/src/androidTest/java/com/team8/notificationinsight/data/local/NotificationProjectionTest.kt`에 알려지지 않은 enum의 디코딩 오류, category NULL/원값 보존, 필수 결과 누락과 손상 근거 TEXT의 SQL/codec 경계 검증을 보완한다. 비어 있지 않은 잘못된 JSON이 SQL 존재 조건을 통과할 수 있음을 명시하고 JSON 의미 검증·제품 오류 공개는 T-12/T-19에 인계한다.
- [ ] T029 `specs/003-room-database-foundation/quickstart.md`의 최종 명령으로 단위 검증·androidTest 빌드·data.local 패키지 instrumentation·release 빌드·Lint를 순서대로 확인하고 `app/schemas/`의 최초 스키마를 최종 대조한다. T026~T028의 새 경계 검증을 포함하며 실제 인증/수집/백업 완료로 해석하지 않는다. 의존: T026~T028.
- [ ] T030 `.gitignore`와 `app/schemas/`를 대조해 생성 스키마 JSON은 공유 대상이고 .db/WAL/SHM·로그·실제 원문·인증 설정·개인 도구는 기존 제외 범위임을 확인한다. 스키마 공유를 위해 개인 파일 제외 규칙을 완화하거나 Git staging/commit/push를 수행하지 않는다. 의존: T029.
- [ ] T031 `specs/003-room-database-foundation/contracts/persistence.md`와 `specs/003-room-database-foundation/quickstart.md`에 실제 내부 DAO 시그니처·관측에 인계할 읽기 형태·생성 스키마 경로를 맞춘다. ScoringSettingsStore/AppImportanceStore/KeywordStore 매핑, KeywordStore의 키워드+규칙 버전 원자 읽기, 후속 contextId/동기 접수/원래 AnalysisInput/활성 조회 책임을 유지하고 개인 실행 결과·완료 체크는 공유 문서에 넣지 않는다. 의존: T030.

## 의존성과 실행 순서

```text
M1  T001 → T002 → T003 → T004
                              ↓
M2  T005 → {T006, T007, T008, T009, T010}
                              ↓ 전체 완료
M3  T011 → {T012, T013} → T014 → T015 → T016 → T017 → T018
                                                                   ↓
M4  T019 → T020 → T021 → T022 → T023 → T024 → T025
                                                                   ↓
M5  {T026, T027, T028} → T029 → T030 → T031
```

- M1~M5 순서는 [구현 계획](./plan.md#구현-순서)을 따른다. 각 M 단위가 끝나면 해당 수용 기준을 확인하고 다음 요청을 기다린다.
- M2 Entity 작성은 T005 이후 병렬 가능하다. 5개 Entity가 모두 준비된 뒤 US1을 시작한다.
- US1의 T012/T013은 fixture와 설계 계약을 기준으로 테스트 파일을 작성하는 작업이다. 실제 DB/Factory가 준비되는 T018에서 실행한다.
- US2는 T018과 M4의 팀원 공통 계약 반영 조건을 모두 충족한 뒤 진행한다. 같은 PreferencesDao와 같은 Database 등록 파일을 수정하므로 작업 ID 순서를 지키고 US1과 US2를 병렬 진행하지 않는다.
- M5의 파일별 검증 코드는 병렬 작성할 수 있고, 공통 빌드·기기 실행은 T029에서 직렬 수행한다.

### 병렬 예시 · US1

T011 완료 후 T012의 DatabaseSchemaTest와 T013의 NotificationProjectionTest를 서로 다른 파일에서 작성할 수 있다. 같은 fixture를 동시에 고치지 않는다. View/Database/Factory 구현과 검증 실행은 이후 ID 순서를 따른다.

### 병렬 예시 · US2

US2 내부의 병렬 묶음은 두지 않는다. T019의 계약 테스트 정의 → T020의 내부 결과 → T021~T023의 동일 DAO 변경 → T024 등록 → T025 검증을 순서대로 수행한다. 다음 단계로 넘어가기 전에 같은 파일의 변경을 정리한다.

## 요구사항별 완료 근거

| 요구 | 작업 연결 | 확인 범위 |
| --- | --- | --- |
| R1 | T006~T010, T014~T018, T029 | 5개 테이블·View·DB 등록·생성 스키마 |
| R2 | T005~T010, T012, T018, T026, T028 | 저장 타입·키/FK/UNIQUE·UID·디코딩 오류 |
| R3 | T019~T025, T027 | 설정 읽기·부분 저장·미저장/오류·규칙/제어 버전 |
| R4 | T019, T021, T025~T027 | 부모 준비+OFF 원자성·동일 OFF·보존·열기와 초기화 구분 |
| R5 | T013~T015, T018, T028 | 수동 우선·광고 NULL 점수·제외·반응·시간 flag |
| R6 | T001~T004, T016~T018, T026, T029~T031 | 생성·공유 수명·스키마 내보내기·보존 |
| R7 | T011~T013, T018~T019, T025~T029 | 합성 Android Room·실패/동시성/재개방·독립 검증 |
| R8 | T020~T025, T031 | 세 Store의 저장 기반·계약/인계. 실제 어댑터와 주입은 후속 |

DB-01/02/03/11/12/16/17/18/19/27/28/33의 저장 계층 수용 기준과 연결한다. DB-34/IFC-34의 현재 인증 문맥·큐 실패, JSON 의미 검증·조건부 분석 저장·실제 제거 시간 측정·처리 방식 10종·백업 제외의 전체 검증은 [후속 검증](./quickstart.md#후속-작업에-남는-검증)에 둔다.

## 단계별 제공 범위

- **첫 구현 단위:** M1의 T001~T004. 의존성 해석·기존 빌드 확인까지만 진행한다.
- **최소 저장 기반:** M1+M2+US1의 T001~T018. 합성 기록의 구조·UID 조회·판정 View를 독립 확인할 수 있는 범위다.
- **T-04 전체:** US2와 M5까지 T001~T031. 설정 원자성과 보존/인계를 포함한다.
- **후속 통합:** 세 Store 어댑터·공개 저장소 주입·실제 수집·분석 실행·처리 방식 집계는 해당 작업 요청에서 진행한다.

각 제공 범위는 문서의 작업 정의이며 구현 완료 상태가 아니다. 작업 분해 이후 명세·계획·작업의 일관성을 확인하고 요청한 구현 단위에 착수한다.
