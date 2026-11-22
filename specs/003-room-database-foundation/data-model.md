# T-04 데이터 모델

정확한 열·타입·NULL·초기값은 [DB 설계 3~6절](../../docs/NotificationInsight-database-design.md#3-공통-형식과-제약)을 기준으로 한다. 이 문서는 Room 클래스와 검증·후속 구현의 경계를 정한다.

## 저장 타입

- Entity의 Kotlin 속성은 `@ColumnInfo`로 기존 snake_case 열 이름에 연결한다.
- UID·내부 ID·패키지는 String, epoch 시각과 버전/generation은 Long, 제거 경과시간은 nullable Long이다. Boolean은 0/1로 저장한다. 세 점수 설정 열은 nullable Int다.
- 기존 공통 enum은 명시적 TEXT 변환을 사용한다. ordinal 저장이나 알 수 없는 식별자의 기본값 대체를 허용하지 않는다. 변환 실패는 데이터 오류로 전달한다.
- 미제공 제목·본문·자동 결과는 NULL로 유지한다. 표시용 문구나 0점/일반 값을 대신 저장하지 않는다.
- 근거 JSON은 nullable String 열로 유지한다. T-04에서 현재 점수식에 종속된 근거 객체를 Entity에 넣지 않는다. JSON 구조 검증·codec은 T-12의 저장/읽기 경계에서 제공한다.
- 공통 `core/model`에 Room annotation·Android Context·DAO 타입을 넣지 않는다.

## Entity 대응

| 클래스 / 테이블 | 키·관계 | 주요 필드와 규칙 | 기준 |
| --- | --- | --- | --- |
| UserPreferencesEntity / `user_preferences` | PK `owner_uid` | `collection_requested=false`, `control_revision=0`, `rules_revision=0`, nullable `keyword_points`·`app_points`·`category_points`. 모두 NULL만 미저장. 기존 행을 덮어쓰지 않음 | DB 4.1절 |
| AppPreferencesEntity / `app_preferences` | PK `(owner_uid, package_name)`, UID FK | `collection_enabled=false`, nullable `app_label_cache`. 수집 선택만 관리하며 선택 해제는 행 삭제가 아님 | DB 4.2절 |
| AppImportanceEntity / `app_importance` | PK `(owner_uid, package_name)`, UID FK | `importance=LOW/HIGH`. 정상 행 없음은 NORMAL, NORMAL 초기화는 이 행만 삭제. 수집 선택과 독립 | DB 4.2.1절 |
| KeywordRuleEntity / `keyword_rules` | PK `(owner_uid, keyword_id)`, UID FK, UNIQUE `(owner_uid, normalized_phrase)` | phrase·normalized_phrase·direction·enabled. 중복 기준은 활성 여부·방향과 무관. 표시문구와 ASCII 소문자 정규화문구 구분 | DB 4.3절 |
| NotificationRecordEntity / `notification_records` | PK `(owner_uid, record_id)`, UID FK | 출처·내용·자동 결과·수동 판정·최초 제거 관측 열을 하나의 원본 행에 저장 | DB 4.4~4.6절 |

알림 필드 묶음은 다음과 같다. 열을 별도 테이블로 나누지 않는다.

| 묶음 | 포함 필드 | 유의점 |
| --- | --- | --- |
| 출처·내용 | system_notification_key, package_name, app_label, title, body, notification_category, first_observed_at, last_content_updated_at, content_version, is_group_summary, is_ongoing | `content_version`은 1 이상. 분류는 nullable 원값, 분류만 바뀌어도 후속 쓰기에서 내용 버전 무효화. 시스템 키·내용으로 중복 병합하지 않음 |
| 분석 상태 | analysis_status, analysis_generation | 고정 식별값과 0 이상 세대. 최초 상태의 WAITING/EXCLUDED 선택은 T-08의 쓰기 검증에서 유형에 맞게 수행 |
| 자동 결과 | analysis_content_version, analysis_rules_revision, analysis_algorithm_version, analysis_decision_rule, analysis_score, auto_importance, analysis_app_importance, analysis_reason_json, analysis_error_code | 전부 nullable. 내부 방식 SCORED는 0~100 점수, AD_LABEL은 점수 NULL·NORMAL. 완료 시 입력 앱 중요도는 두 방식 모두 필수 |
| 사용자 판정 | user_importance | nullable IMPORTANT/NORMAL. 자동 결과와 독립이며 자동 갱신 시 덮어쓰지 않음 |
| 제거 관측 | removed_observed_at, removal_reason, removal_elapsed_ms | 미관측은 NULL, 시각·사유는 함께 저장. 클릭·사용자 삭제·기타 제거의 같은 연속 구간 유효 단조 측정값. NULL은 시간 모름이며 epoch 차로 추정하지 않음 |

세 점수는 모두 NULL이거나 모두 유효해야 한다. 정상 미저장만 ScoringSettings.DEFAULT(40/20/5)로 해석하고, keyword/app 점수는 0~50·category는 0~20의 5점 단위로 검증한다. 부분 NULL·손상·조회 실패는 데이터/읽기 오류다. 저장 전후 유효값이 같으면 rules_revision을 늘리지 않는다.

analysis_decision_rule은 DB 내부 SCORED/AD_LABEL 식별자다. 공개 AnalysisOutput·AutomaticAnalysis에 새 decisionRule을 요구하지 않는다. 단일 AnalysisReasons와 당시 앱 중요도는 [공통 분석 계약](../../docs/NotificationInsight-interface-design.md#91-모델과-계산)을 따른다. 광고의 baseScore·설정·분류는 입력 스냅샷이며 실제 점수 합계로 표시하지 않는다.

## FK·인덱스

- 네 자식 테이블의 `owner_uid`는 부모 PK를 참조한다. `ON DELETE RESTRICT`, `ON UPDATE NO ACTION`이며 UID를 변경하지 않는다.
- app_importance와 app_preferences의 패키지 사이에는 FK를 두지 않는다. 중요도만 먼저 설정해도 수집 선택을 생성하지 않는다.
- 기록의 package_name은 앱 설정 행의 FK가 아니다. 과거 근거의 키워드 ID도 FK로 묶지 않는다.
- 기록 인덱스: `(owner_uid, first_observed_at, record_id)`, `(owner_uid, package_name, first_observed_at, record_id)`.
- 키워드 고유 인덱스: `(owner_uid, normalized_phrase)`.
- 자식의 복합 PK는 UID가 선두다. 생성 스키마·Room 경고로 FK 탐색 인덱스를 확인하고 같은 목적의 인덱스를 중복 추가하지 않는다.
- 조회 정렬은 `first_observed_at DESC, record_id ASC`를 기준으로 한다.

PK/FK/UNIQUE/NOT NULL은 생성 스키마의 실제 제약이다. 빈 식별자·점수 범위·열거값·상태 연동은 저장 검증의 책임이며 Room 선언이 모든 CHECK를 생성한다고 가정하지 않는다.

## 읽기 전용 View

`NotificationProjection`은 `notification_projection`에 대응하며 Database의 views 목록에 등록한다. 원본 열과 아래 계산값을 제공한다.

| 계산값 | 기준 |
| --- | --- |
| is_excluded | 그룹 요약 또는 지속 알림 |
| has_valid_auto_analysis | 아래 유효 자동 판정 조건을 모두 만족하면 1, 나머지는 0 |
| effective_importance | user_importance가 있으면 우선 사용, 아니면 유효 자동 판정, 그 외 NULL |
| reaction_state | 유효 제거 미관측은 UNOBSERVED, 사유 1은 CLICK, 2/3은 DISMISSED, 나머지 관측 사유는 OTHER |
| has_valid_removal_elapsed | 유효 제거 관측과 0 이상 removal_elapsed_ms 존재. 사유에 제한하지 않음 |

- 제외 유형도 수동 IMPORTANT이면 전체 보관함 기준 A에 포함된다. 기본 통계의 N/I/C/D 등에서는 제외한다.
- WAITING/RUNNING/FAILED 또는 낡은 내용 버전의 자동 중요를 확정 중요로 계산하지 않는다. 수동 판정은 별도로 유지한다.
- 저장 당시 rules revision과 algorithm version은 스냅샷이다. 현재 사용자 규칙과 다르다는 이유만으로 과거 결과를 무효화하는 조건을 추가하지 않는다.
- View의 SQL 조건과 JSON 검증은 아래 기준으로 구분한다. SQL 조건만으로 JSON 구조의 유효성까지 보장하지 않는다.
- 모든 DAO 조회에 `owner_uid`를 명시한다. T-04의 최소 조회는 UID+recordId 단건 조회이며 목록·검색·집계 API는 T-08/T-19에서 추가한다.
- View에 INSERT/UPDATE/DELETE하지 않는다. 집계용 캐시·날짜 더미 행을 만들지 않는다.

### 유효 자동 판정 조건

`has_valid_auto_analysis`는 다음 조건을 모두 만족할 때만 1이다. 조건이 거짓이거나 필수값이 NULL이면 0이며, flag 자체는 NULL이 되지 않는다.

| 검사 대상 | View에서 요구하는 조건 |
| --- | --- |
| 알림 유형 | `is_group_summary=0`이며 `is_ongoing=0` |
| 상태 | `analysis_status=COMPLETED` |
| 내용 버전 | `content_version>=1`, `analysis_content_version`이 NULL이 아니며 현재 `content_version`과 같음 |
| 내부 방식·점수·자동 판정 | SCORED는 0~100 점수와 IMPORTANT/NORMAL/REVIEW, AD_LABEL은 NULL 점수와 NORMAL. 다른 조합은 무효 |
| 분석 당시 앱 중요도 | `analysis_app_importance`가 LOW·NORMAL·HIGH 중 하나 |
| 분석 당시 규칙 버전 | `analysis_rules_revision`이 NULL이 아니며 0 이상 |
| 알고리즘 버전 | `analysis_algorithm_version`이 NULL이 아니며 `length(trim(analysis_algorithm_version))>0` |
| 근거 문자열 | `analysis_reason_json`이 NULL이 아니며 `length(trim(analysis_reason_json))>0` |
| 오류 코드 | `analysis_error_code IS NULL` |

이 표는 SQL로 검사할 수 있는 조건이다. 버전·근거의 trim 조건은 앞뒤 일반 공백 제거 후 빈 문자열인지 확인하는 조건이며, JSON 내용·허용 형식 검증을 뜻하지 않는다.

`effective_importance`는 유효한 수동 판정이 있으면 이를 먼저 사용한다. 수동 판정이 없고 위 flag가 1이면 자동 판정을 사용하며, 그 외는 NULL이다. 수동 IMPORTANT는 제외 유형에도 적용한다. 잘못된 enum 식별자는 기존 변환 오류 정책을 따르며 자동 판정이나 NORMAL로 대체하지 않는다.

점수에서 판정을 다시 계산하거나 현재 규칙/알고리즘 버전과의 일치를 요구하지 않는다. 분석 generation의 최신성은 T-12가 결과 커밋 시 검사하며, 이를 위해 별도 이력 열을 추가하지 않는다.

### JSON 검증과 후속 읽기 경계

- T-04의 View는 근거 TEXT의 존재·빈 문자열 여부만 검사한다. SQLite JSON 함수를 사용하지 않으며, 위 SQL 조건을 만족하는 문자열도 형식이 잘못됐을 수 있다.
- T-12는 버전을 해석하는 codec으로 JSON 구문·형식 버전·필수 항목·값 형식을 검증한 결과만 COMPLETED로 저장한다. 점수·판정·내용 버전·근거는 해당 결과의 한 트랜잭션에서 반영한다.
- codec은 AnalysisReasons(formatVersion=2)의 scoring·category·기여·일치 키워드·예외 사유를 검증한다. AD_LABEL의 단일 광고 사유·0 기여·빈 일치 키워드와 내부 방식/NULL 점수의 일치도 T-12에서 검사한다. appImportanceUsed·규칙 버전은 원래 AnalysisInput에서 저장한다.
- 읽을 때 손상된 JSON이나 지원하지 않는 형식 버전을 발견하면 데이터 오류로 처리한다. 이를 일반·0점·빈 근거로 바꾸거나 해당 행을 조용히 제외하지 않는다.
- T-12/T-19의 제품 읽기·집계 경계는 유효 JSON 검증을 공통 전제로 사용한다. 동일 조회 대상에서 손상을 발견하면 목록·상세·집계에 같은 데이터 오류 정책을 적용하고, 해당 집계를 정상 확정값으로 공개하지 않는다. SQL 집계 성공만으로 JSON 검증 성공을 판단하지 않는다.
- codec과 읽기 오류 경계가 연결되기 전에는 실제 자동 분석 결과를 제품 조회·집계에 연결하지 않는다. 이 연결은 T-04의 합성 DB 검증과 구분한다.

## 상태 전이의 구현 경계

| 전이·변경 | T-04 범위 | 후속 범위 |
| --- | --- | --- |
| 부모 없음 → 기본 설정 | 원자 기본 생성, 기존 행 유지 | 인증 문맥 확인·호출 시점은 T-06/T-07 |
| 직접 인증·강제 OFF 준비 | 부모 준비+OFF, 실제 변경 시 제어 버전 증가 | 기동 접수 차단·이유별 준비/복원·보호 기록·멱등성은 T-06 |
| PROCESS_RESTORE의 기존 설정 | UID 범위 ensureUser/readSnapshot, 기존 ON·제어 버전 보존 | 같은 버전 허용 기록·권한/앱/쓰기 조건을 T-06에서 검증한 뒤에만 재개 |
| 선택·수집 의사 변경 | 기대 버전 검사와 부분 저장, 마지막 선택 해제 OFF 원자화 | 최신 명령·접수·재시도는 T-06 |
| 앱 중요도 변경 | 별도 중요도 행 저장/삭제+규칙 버전 원자 저장, 수집 선택 보존 | Room AppImportanceStore·RuleRepository 주입은 양승훈, 공개 저장소/UI는 팀원 계약 사용 |
| 판정 기준 점수 변경 | 세 열 원자 저장·유효값 변경만 규칙 버전 증가 | Room ScoringSettingsStore 주입은 양승훈, 공개 ScoringSettingsRepository/UI는 팀원 계약 사용 |
| 키워드 변경 | Entity·고유 인덱스와 Store 매핑 제공 | Room Keyword DAO/Store는 양승훈, 정규화·공개 CRUD 저장소는 T-03/T-10 계약 사용 |
| 알림·분석 상태 변경 | 저장 필드·View만 제공 | 신규/갱신/제거/삭제는 T-08/T-09, 분석 시작/완료/실패는 T-12 |

## 파일 DB와 스키마

`NotificationInsightDatabase`와 `DatabaseFactory`는 version 1·이름·5개 Entity·View를 등록하고 제품 경로의 파괴적 migration을 허용하지 않는다. factory에는 인증·수집 시작·전체 UID OFF·데이터 초기화 부작용을 넣지 않는다.

### DB 객체의 소유와 수명

- 제품 DB는 단일 프로세스에서 파일당 한 인스턴스를 사용한다. `DatabaseFactory`가 applicationContext로 준비한 인스턴스를 앱 범위 소유자가 보관하고, 후속 저장소는 같은 DB에서 얻은 DAO를 주입받는다. Activity·화면 Context를 보관하지 않는다.
- 최초 생성과 공개는 동시 호출에 안전해야 한다. 반복·동시 획득은 같은 인스턴스를 반환하며, 저장소마다 별도 DB를 만들지 않는다.
- 제품 인스턴스는 프로세스 수명 동안 유지한다. 개별 DAO·저장소·화면은 공유 DB를 닫지 않는다. 보장되지 않는 프로세스 종료 콜백에 close를 의존하지 않는다.
- UID 전환·로그아웃은 T-06/T-07의 수집 차단·기존 요청 종료·조회 문맥 교체로 처리한다. 공유 DB의 close·재생성·파일 삭제를 수행하지 않는다. 다른 UID의 자료는 기존 소유자 조건으로 분리한다.
- 명시적 종료가 필요한 테스트·전용 호스트에서는 앱 범위에 해당하는 소유자가 모든 사용 종료를 확인한 뒤 close한다. 닫힌 인스턴스를 다시 배포하지 않는다.
- 테스트는 제품 공유 인스턴스와 분리된 자체 소유자·in-memory DB 또는 전용 이름의 파일 DB를 만들고 정리한다. singleton 동시 획득 검증도 테스트 전용 소유자에서 수행한다.
- T-04는 이 생성 경계를 제공하고, 기존 샘플을 실제 DB로 바꾸는 주입 연결은 후속 작업에 둔다.

근거: [Room 단일 프로세스 인스턴스 안내](https://developer.android.com/training/data-storage/room).

### 스키마와 파일 보존

`app/schemas` 아래의 생성 JSON은 공유하며 실제 `.db`·WAL·SHM과 개인 자료는 공유하지 않는다. 실제 파일 열기와 백업 제외 검증은 구분한다. 최초 스키마 확정 이후의 변경에는 migration 영향 검토가 필요하다.
