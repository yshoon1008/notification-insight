# T-04 Room 기반 구축 구현 계획

**작업 범위:** Room 5개 Entity·공통 View·기본 설정 DAO(수집·선택·중요도·점수)

**기준일:** 2026-11-20

**요구 근거:** [T-04 범위](./spec.md), [팀 DB 설계](../../docs/NotificationInsight-database-design.md), [팀 구현 작업 계획](../../docs/NotificationInsight-implementation-plan.md)

## Summary

단일 app 모듈의 `data/local`에 Room 저장 기반을 둔다. 기준 DB 설계의 5개 테이블을 구현하고, 설정의 부분 갱신·버전·UID 범위와 공통 판정 View를 먼저 검증한다. 실제 알림 저장과 인증·수집 제어 연결은 후속 작업에서 수행한다.

평가 로직은 Entity에 구현하지 않는다. 분류·세 점수·점수 없는 광고 완료·모든 제거 사유의 경과시간을 저장 규격에 반영하고 분석기·근거 변환·조건부 결과 저장을 T-11/T-12에 연결한다. 공개 API는 [인터페이스 설계 1.2절](../../docs/NotificationInsight-interface-design.md#12-공개-계약과-통합-경계)의 팀원 계약을 사용한다.

## Technical Context

| 항목 | 계획 |
| --- | --- |
| 구조·언어 | Kotlin, 단일 Android app 모듈. 공통 모델·인터페이스에 Room 타입을 넣지 않음 |
| 기존 빌드 | AGP 9.3.2, Gradle 9.5.0, Gradle JDK 25, Java 대상 17, Compose compiler 2.2.10 유지 |
| Android | minSdk 26, compileSdk/targetSdk 37 |
| 추가 의존성 | Room runtime/compiler/testing·Room Gradle 플러그인 2.8.5, KSP2 2.3.12 |
| Android 검증 | AndroidX Test core/runner 1.7.0, ext.junit 1.3.0, AndroidJUnitRunner |
| 저장 | `notification_insight.db`, version 1, 영속 테이블 5개와 읽기 전용 View 1개 |
| 저장 경계 | 세 Store의 테이블/DAO 매핑 정의. 실제 어댑터·공개 Repository 주입은 후속 통합 |
| 스키마 | `app/schemas` 아래 생성 JSON 보존, 실제 생성 variant 경로 확인, 파괴적 migration 금지 |
| 실행 제약 | DB 작업은 메인 스레드 밖에서 실행. `allowMainThreadQueries`는 제품 경로에서 사용하지 않음 |
| 규모·성능 | UID별 로컬 기록. 목록·앱별 기간 조회용 복합 인덱스를 적용하며, 근거 없는 성능 수치를 새로 약속하지 않음 |

버전 선택과 대안은 [기술 선택](./research.md)에 둔다. 정확한 기존 빌드 조합의 호환성은 첫 구현 단위에서 확인한다.

## Constitution Check

| 원칙 | 설계에 적용할 기준 |
| --- | --- |
| 한 기능·한 단계 | T-04만 분해한다. 별도 요청 없이 후속 수집·인증·화면 연결이나 전체 구현을 시작하지 않는다. |
| 기존 결정 재사용 | 테이블·View·제약은 팀 DB 설계를 참조하며 기존 제품 명세를 다시 작성하지 않는다. |
| 공통 계약·단일 모듈 | `core`와 공개 Repository 계약은 유지한다. 신규 저장 DTO·DAO는 내부 구현으로 둔다. |
| UID·원본 보존 | UID 조건과 FK를 적용하고 합성 자료로 검증한다. DB 행 존재를 인증으로 취급하지 않는다. |
| 공유 경계 | 공유 문서는 설계·작업 정의·실행 방법만 포함한다. 개인 실행 결과·완료 체크는 `.local`에 둔다. |
| 기존 작업 보존 | 기존 샘플·debug 확인 화면·release 진입·기존 NotificationInsight 프로젝트를 보존한다. |

계획 단계와 구현 착수 전 동일 기준을 적용한다. DB 트랜잭션과 명령 순서 보장, 파일 재개방과 수집 초기화의 역할을 혼동하지 않는다.

## Project Structure

### 설계 문서

```text
specs/003-room-database-foundation/
├── spec.md
├── plan.md
├── research.md
├── data-model.md
├── contracts/persistence.md
├── quickstart.md
└── tasks.md
```

상세 작업과 의존성은 [작업 목록](./tasks.md)을 따른다.

### 예정 코드 경로

아래 Kotlin 경로의 기준 패키지는 `app/src/main/java/com/team8/notificationinsight`다.

```text
data/local/
├── NotificationInsightDatabase.kt
├── DatabaseFactory.kt
├── entity/
│   ├── UserPreferencesEntity.kt
│   ├── AppPreferencesEntity.kt
│   ├── AppImportanceEntity.kt
│   ├── KeywordRuleEntity.kt
│   └── NotificationRecordEntity.kt
├── converter/DbEnumConverters.kt
├── view/NotificationProjection.kt
└── dao/
    ├── PreferenceModels.kt
    ├── PreferencesDao.kt
    └── NotificationProjectionDao.kt

app/schemas/                         # Room 생성 스키마 JSON
app/src/androidTest/java/com/team8/notificationinsight/data/local/
├── DatabaseSchemaTest.kt
├── PreferencesDaoTest.kt
├── NotificationProjectionTest.kt
└── fixture/                         # 합성 입력·테스트 전용 쓰기 도우미
```

빌드 변경 대상은 `gradle/libs.versions.toml`, 루트·app의 `build.gradle.kts`다. schema JSON을 instrumentation assets에서 읽을 수 있도록 앱 테스트 소스 설정도 연결한다. 공개 Repository 구현이나 제품 알림 쓰기 DAO를 이 단계에 추가하지 않는다.

## 구현 순서

각 단위를 별도로 요청·검토할 수 있게 나눈다. 순서는 M1 → M2 → M3 → M4 → M5다.

| 단위 | 구현 내용 | 경계·확인 기준 |
| --- | --- | --- |
| M1 의존성·코드 생성 설정 | Room/KSP 버전 카탈로그·플러그인·compiler 연결, schemaDirectory와 instrumentation 기반 설정 | 기존 빌드 스택 유지, 플러그인/의존성 해석·기존 debug 빌드 확인. Entity가 없는 상태에서 생성 구현체를 요구하거나 빈 DB를 만들지 않음 |
| M2 Entity·저장 형식 | 5개 Entity, 정확한 열 이름·NULL·기본값·PK/FK/UNIQUE·인덱스, 명시적 enum 변환 | 점수 세 열의 미저장 NULL·별도 중요도·분류·내부 분석 방식·제거 시간 포함. enum ordinal·가짜 기본값·임의 중복 병합 금지 |
| M3 View·DB 등록 | 공통 View, Database version 1·exportSchema, 앱 범위 공유 factory, UID+recordId 조건의 최소 읽기 DAO | 5개 Entity와 View 등록 후 KSP 생성·스키마 확인. SCORED/AD_LABEL 조건·제거 시간 유무·단일 인스턴스/동시 획득/소유자 책임 적용 |
| M4 기본 설정 DAO | UID별 부모/점수/중요도 읽기, OFF 초기화, 제어 버전 조건부 갱신, 선택 저장·마지막 해제 OFF, 별도 중요도와 점수·규칙 버전 원자 갱신 | [내부 저장 계약](./contracts/persistence.md)의 미저장/손상·부분 변경·동일값·충돌·오류 구분 적용. 세 Store의 실제 어댑터와 Controller/Repository 주입은 후속 통합 |
| M5 DB 경계 검증 | in-memory FK/중복·UID·설정 원자성·View 경계값, 테스트 소유자의 DB 동시 획득·파일 재개방, 최종 스키마 확인 | [검증 절차](./quickstart.md)의 기대 결과로 확인. 실제 알림 수집·통계·인증·기기 백업 전체 완료로 확대하지 않음 |

M3부터 스키마 검증을 병행하고 M4 변경과 함께 관련 DAO 검증을 추가한다. M5는 남은 경계 사례와 스키마 일치를 확인하는 단위다.

## 데이터·계약 기준

- 정확한 열·관계는 [데이터 모델](./data-model.md)과 기준 DB 설계를 따른다.
- DB 객체는 [소유와 수명](./data-model.md#db-객체의-소유와-수명)에 따라 applicationContext로 한 번 준비해 공유한다. 생성은 동시 호출에 안전해야 하며, UID 전환·로그아웃은 공유 DB의 close·재생성 대신 수집·조회 문맥을 교체한다. 테스트 인스턴스는 별도로 소유·종료한다.
- View의 유효 자동 판정은 [열별 조건표](./data-model.md#유효-자동-판정-조건)를 모두 만족해야 한다. 필수 NULL은 유효 아님, flag는 0/1이며, 수동 판정을 먼저 적용한다. JSON 구조 검증과 공통 읽기 오류는 [T-12/T-19 인계 기준](./data-model.md#json-검증과-후속-읽기-경계)에 둔다.
- 설정 트랜잭션은 [내부 저장 계약](./contracts/persistence.md)을 따른다. 관련 열 변경과 revision 증가는 한 번에 커밋한다.
- 점수는 모두 NULL일 때만 미저장이다. 미저장을 DEFAULT로 해석한 전후 유효값으로 변경을 판단하며 부분 NULL·읽기 실패는 오류다. 중요도 NORMAL은 app_importance 행만 삭제한다.
- RuleCatalog·서로 다른 화면 Flow로 분석 입력을 만들지 않는다. 실제 입력 확보와 원래 AnalysisInput을 받는 applyAnalysis 연결은 T-12다.
- 수집 요청과 앱 선택은 기대 제어 버전으로 저장하고, 충돌 시 최신 명령만 재시도할 책임은 T-06에 둔다.
- 직접 인증의 OFF 저장 연산은 T-04, PROCESS_RESTORE의 기존 설정 조회·재개 보호 기록/준비·READY 중복 방지·실시간 차단은 T-06에 둔다. DB 생성 시 모든 UID를 일괄 OFF로 바꾸지 않는다.
- enum·범위·상태 연동을 검증할 저장 경계가 생기기 전에는 실제 알림 입력을 연결하지 않는다. 근거 JSON codec과 분석 결과 쓰기 불변식은 T-12의 인계 조건이다.

## 후속 연결과 담당

| 경계 | T-04가 제공할 것 | 연결 작업·담당 기준 |
| --- | --- | --- |
| 수집 제어 | 설정 DAO·OFF 초기화·제어 버전 충돌 | T-06, 양승훈: 문맥·최신 요청·초기화 상태·실시간 차단 |
| 알림 저장 | 원본 Entity·View·키·인덱스 | T-08/T-09, 양승훈: 기록 쓰기·부분 갱신·삭제·수집 큐 |
| 키워드·점수·중요도 | Keyword Entity·UID별 unique, 점수/중요도 DAO, 세 Store 매핑 | Room Keyword DAO·Store 어댑터·주입은 양승훈. T-10 공개 규칙 저장소는 진승재, 점수/중요도 저장소·화면은 김현우 코드 사용 |
| 평가·결과 반영 | nullable 점수·AD_LABEL 내부 방식·내용/규칙 버전·generation | T-11 김현우 분석기 사용, T-12 양승훈: 단일 근거 codec·원래 AnalysisInput·조건부 결과 저장 |
| 리포트 | 공통 View·UID 조건·removal_elapsed_ms | T-19 김현우: Summary DAO·Repository·UI. 양승훈: DB·활성 조회·처리 방식 모델 연결. 날짜/30분 경계·조회 세대는 후속 통합 |

테이블·공통 View·Database 등록은 양승훈의 통합 범위로 두고 기능별 중복 스키마를 만들지 않는다. 세부 분담은 팀 구현 작업 계획의 기준을 따른다.

## 검증 범위와 인계 조건

T-04는 DB-01·DB-03의 저장 계층, DB-02의 UNIQUE, DB-11/12/16의 View 계산, DB-17의 최초 스키마·재개방, DB-18/19의 OFF 저장 부분, DB-27/33의 점수/중요도 저장, DB-28의 광고 SQL 유효 조건을 확인한다. 각 DB 확인 ID의 전체 수용 기준은 [DB 설계 11절](../../docs/NotificationInsight-database-design.md#11-설계-완료-조건)에 유지한다. 광고 근거 JSON의 의미·실제 제거 시간 측정은 각각 T-12·T-05/T-09의 검증이다.

명령 큐·실제 수집·분석 경합·삭제 보호·날짜 변경·백업 제외·인증 문맥의 전체 검증은 해당 연결 작업의 범위다. DB-34·IFC-34의 현재 contextId·동기 접수·큐 실패는 통합 담당이 실제 저장소 진입에 연결한다. 예를 들어 Room의 Flow만으로 날짜 변경을 해결하지 않으며, T-19가 CalendarRefreshSource와 새 기간 경계를 전달해야 한다. 처리 방식은 현재 관측과 같은 readAt으로 계산하며 영속 상태 열로 추가하지 않는다.

실행 순서와 기대 결과는 [quickstart](./quickstart.md)에 둔다. 개인 결과를 공유 설계 문서의 통과 표시로 바꾸지 않는다.

## Complexity Tracking

추가 모듈·서버·DI 프레임워크·영속 큐·보관함 복사 테이블은 도입하지 않는다. 기존 원칙에 대한 예외를 계획하지 않는다.
