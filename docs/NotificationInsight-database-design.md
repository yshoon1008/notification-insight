# NotificationInsight DB 설계서

| 항목 | 내용 |
| --- | --- |
| 문서 버전 | 1.1 |
| 작성일 | 2026-11-05 |
| 수정일 | 2026-11-23 |
| 기준 | [기능 명세서](./NotificationInsight-specification.md) · [화면 흐름 설계서](./NotificationInsight-screen-flow.md) |
| 저장소 | 앱 전용 로컬 Room DB |
| 초기 스키마 버전 | 1 |
| DB 파일명 | notification_insight.db |
| 설계 범위 | 테이블·관계·제약·조회 기준·트랜잭션·메모리 상태 경계 |
| 후속 설계 | 공통 모델·저장소·인증·분석기·화면 연결 인터페이스 |

이 문서는 논리·저장 설계다. SQL은 동작을 설명하는 예시이며 실제 DB·Entity·DAO를 생성하거나 실행한 결과가 아니다.

Room 연결은 [공통 인터페이스 설계](./NotificationInsight-interface-design.md)의 ScoringSettingsStore·AppImportanceStore·KeywordStore를 따른다. 공개 메서드와 분석 모델은 유지하고, 트랜잭션·인증 문맥·쓰기 순서·현재 관측은 내부 통합 경계에서 보장한다.

## 1. 설계 요약

- 영속 테이블은 사용자 설정·수집 앱 설정·앱 중요도·키워드·알림 기록의 5개로 구성한다.
- 보관함·반응 분류·통계는 같은 알림 기록에서 조회한다. 원문 복사본·보관 이력·통계 캐시 테이블을 만들지 않는다.
- 모든 데이터의 소유자는 Firebase UID다. Firebase 인증 정보는 본 DB에 저장하지 않는다.
- 수집 구간·활성 알림 연결·현재 구간의 삭제 억제는 메모리에서 관리한다.
- 새 프로세스는 준비 중 접수를 차단하고 기존 UID의 저장 ON·재개 보호 기록·현재 조건을 확인한 뒤에만 재개한다(8.4절).
- 신규 기록 생성과 기존 기록 갱신을 구분한다. 분석·반응·수동 판정은 없는 기록을 INSERT하지 않는다.
- 내용 버전과 분석 요청 세대를 함께 검사해 오래된 결과를 거부한다.
- 집계는 같은 읽기 기준으로 수행하고 홈·보관함·통계의 포함 범위를 명시한다.

### 1.1 구조

```mermaid
erDiagram
    user_preferences ||--o{ app_preferences : owns
    user_preferences ||--o{ app_importance : owns
    user_preferences ||--o{ keyword_rules : owns
    user_preferences ||--o{ notification_records : owns

    user_preferences {
        string owner_uid PK
        boolean collection_requested
        long control_revision
        long rules_revision
        int keyword_points
        int app_points
        int category_points
    }
    app_preferences {
        string owner_uid PK
        string package_name PK
        boolean collection_enabled
    }
    app_importance {
        string owner_uid PK
        string package_name PK
        string importance
    }
    keyword_rules {
        string owner_uid PK
        string keyword_id PK
        string phrase
        string normalized_phrase
        string direction
        boolean enabled
    }
    notification_records {
        string owner_uid PK
        string record_id PK
        string package_name
        string notification_category
        long content_version
        long analysis_generation
        string analysis_decision_rule
        string user_importance
        int removal_reason
        long removal_elapsed_ms
    }
```

동일한 UID가 같은 로컬 사용자 공간을 뜻한다. 앱 설정과 알림 사이, 키워드와 과거 분석 근거 사이에는 외래 키를 두지 않는다. 설정 삭제·앱 제거가 과거 기록이나 근거를 지우면 안 되기 때문이다.

## 2. 저장 범위

| 데이터 | 보관 위치 | 복원 기준 |
| --- | --- | --- |
| 수집 시작 의사의 마지막 저장 성공 값 | user_preferences | 같은 UID의 기동 복원 후보. 재개 보호 기록·현재 조건과 함께 검증 |
| 자동 재개 허용·차단 | ResumeGuardStore의 기기 전용 보조 기록 | UID·controlRevision과 현재 조건으로 검증. 원문·구간을 보관하지 않음 |
| 수집 앱 선택 | app_preferences | 같은 UID·패키지 |
| 앱 중요도 | app_importance | 같은 UID·패키지, 수집 선택과 독립 |
| 키워드 | keyword_rules | 같은 UID |
| 키워드·앱·분류 점수 | user_preferences | 같은 UID, 저장 성공 후 새로 시작하는 분석부터 적용 |
| 원문·유효 자동 결과·사용자 판정·제거 관측 | notification_records | 같은 UID·recordId |
| 현재 인증 상태·토큰 | Firebase 인증 SDK | SDK의 인증 상태 확인 |
| 실제 권한·리스너 연결 | OS·실행 상태 | 현재 상태를 재확인 |
| 활성 키와 recordId 연결 | 메모리 | 현재 수집 구간에서만 유효 |
| 삭제한 활성 키 억제 | 메모리 | 현재 수집 구간에서만 유효 |
| 최신 제어 요청·즉시 중지·오류 차단 | 메모리 | 현재 실행의 사용자 의도와 오류 |
| 화면 복귀·필터·스크롤·편집 초안 | 화면 상태 | 같은 UID에서 유효한 문맥만 복원 |

메모리 상태를 DB의 과거 알림 키로 재구성하지 않는다. 프로세스·연결 구간을 넘는 알림 복구와 영속 삭제 억제는 제공하지 않는다.

## 3. 공통 형식과 제약

| 항목 | 저장 기준 |
| --- | --- |
| UID·내부 ID·패키지 | TEXT |
| 시각 | INTEGER, Unix epoch 밀리초 |
| 버전·세대 | INTEGER, Kotlin Long 범위 |
| 논리값 | INTEGER, 0 또는 1 |
| 열거값 | TEXT의 고정 식별값 |
| 미제공 제목·본문 | NULL. 표시용 대체 문구를 저장하지 않음 |
| JSON | 구조가 검증된 TEXT. SQLite JSON 함수에 의존하지 않음 |

- UID·패키지·내부 ID의 빈 문자열은 거부한다. 내부 ID는 생성 후 재사용하지 않는다.
- 복합 PK·FK·UNIQUE·NOT NULL은 실제 DB 제약으로 적용한다.
- 점수·버전 범위, 열거값, 여러 필드의 상태 연동은 저장소의 트랜잭션에서 검증한다. 표에 기재한 범위가 Room에서 자동 CHECK로 생성된다고 가정하지 않는다.
- 잘못된 열거값·손상된 JSON을 보통·일반·0점으로 조용히 대체하지 않는다. 데이터 오류로 구분한다.
- 시각은 내용 버전·명령 순서·경과 시간의 대용으로 사용하지 않는다.

Room의 복합 키와 고유 인덱스로 소유자별 식별·중복 제약을 표현한다. [Room Entity 문서](https://developer.android.com/training/data-storage/room/defining-data)

## 4. 테이블 설계

### 4.1 user_preferences

인증 계정 자체가 아닌, 해당 UID의 로컬 설정을 보관하는 부모 행이다.

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| owner_uid | TEXT | 불가 | PK | 소유 UID |
| collection_requested | INTEGER | 불가 | 0, 0/1 | 마지막 저장 성공 값. 기존 UID 복원은 보존하고 8.4절로 검증 |
| control_revision | INTEGER | 불가 | 0, 0 이상 | 수집 제어 값의 저장 버전 |
| rules_revision | INTEGER | 불가 | 0, 0 이상 | 키워드·앱 중요도·판정 기준 점수의 설정 버전 |
| keyword_points | INTEGER | 허용 | NULL 또는 0~50·5의 배수 | 증가/감소 키워드 기여의 크기 |
| app_points | INTEGER | 허용 | NULL 또는 0~50·5의 배수 | 높음/낮음 앱 기여의 크기 |
| category_points | INTEGER | 허용 | NULL 또는 0~20·5의 배수 | 증가/감소 알림 분류 기여의 크기 |

- UID가 확인된 뒤 행이 없으면 수집 OFF·버전 0·세 점수 NULL로 한 번 생성한다. 기존 설정 전체를 덮어쓰지 않으며 직접 인증의 OFF 준비와 기존 UID의 조회/조건부 복원은 8.4절에 따라 구분한다.
- 조회·초기화 실패를 기본값으로 간주하지 않는다.
- 로그인 여부·이메일·비밀번호·토큰은 저장하지 않는다.
- 부모 설정 행이 존재한다는 사실을 현재 로그인 상태의 증거로 사용하지 않는다. UID는 인증 연결 계층이 확인해 전달한다.
- 규칙 변경은 rules_revision만, 수집 제어 변경은 control_revision과 해당 값만 갱신한다.
- 세 점수는 모두 NULL이거나 모두 유효한 정수여야 한다. 모두 NULL은 저장한 적 없음이며 정상 조회·분석 스냅샷에서만 ScoringSettings.DEFAULT(40/20/5)로 해석한다. 부분 NULL·범위/5점 단위 위반은 손상으로 처리한다.
- 세 점수는 한 설정 묶음으로 검증·저장하고 기본값 복원도 같은 경로를 쓴다. 저장 전 유효값(미저장은 DEFAULT)과 비교해 실제 값이 바뀔 때만 rules_revision을 한 번 증가시킨다. NULL 묶음을 명시적 기본값으로 저장해도 유효값이 같으면 버전은 유지한다. 키워드·앱 중요도·수집 선택·제어 버전은 덮어쓰지 않는다.
- 부모 준비 실패·미완료, 조회 실패나 저장 값 손상을 미저장으로 대체하지 않는다. 저장 요청의 범위·5점 단위 위반은 변경 없이 거부하고 이미 저장된 값의 손상은 데이터 오류로 구분한다.
- 로그아웃·권한 회수·마지막 앱 해제·사용자 중지는 collection_requested를 0으로 저장한다.
- 단순 화면 이동·일시 연결 단절만으로 이 값을 끄지 않는다.

### 4.2 app_preferences

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| owner_uid | TEXT | 불가 | 복합 PK·FK | 소유 UID |
| package_name | TEXT | 불가 | 복합 PK | 앱 식별자 |
| collection_enabled | INTEGER | 불가 | 0, 0/1 | 수집 대상 선택 |
| app_label_cache | TEXT | 허용 | NULL | 확인한 앱 표시명 캐시 |

PK는 (owner_uid, package_name)이다.

- 행이 정상적으로 없으면 미선택이다. 조회 실패는 미선택이 아니다.
- 이 테이블은 수집 선택과 표시명 캐시만 저장한다. 앱 중요도는 별도 app_importance에서 관리한다.
- 선택 해제 시 행을 삭제하지 않고 collection_enabled만 0으로 바꾼다.
- 앱 이름·표시명 캐시 변화는 분석 규칙 변경으로 세지 않는다.
- 마지막 선택 앱 해제와 collection_requested=0 갱신은 같은 트랜잭션으로 처리한다.
- 현재 노출되지 않는 앱의 설정을 자동 삭제하지 않는다.

### 4.2.1 app_importance

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| owner_uid | TEXT | 불가 | 복합 PK·FK | 소유 UID |
| package_name | TEXT | 불가 | 복합 PK | 앱 식별자 |
| importance | TEXT | 불가 | LOW·HIGH | 보통이 아닌 앱 중요도 |

PK는 (owner_uid, package_name)이다. 정상적으로 행이 없으면 NORMAL이다. NORMAL 저장·초기화는 해당 중요도 행만 삭제하고 app_preferences의 선택·표시명은 건드리지 않는다. 중요도 행은 수집 선택 행 없이 존재할 수 있으며 두 테이블의 패키지 사이에 FK를 두지 않는다.

- AppImportanceStore.observe는 이 UID의 저장된 중요도 맵을 반환한다. 조회 실패를 빈 맵으로 바꾸지 않는다.
- 중요도 실제 변경·초기화와 user_preferences.rules_revision 증가는 같은 트랜잭션이다. 기존 값과 같거나 이미 없는 NORMAL 초기화는 버전을 늘리지 않는다.
- 중요도를 먼저 설정해도 수집 선택을 생성하지 않는다. 수집 선택 변경·해제는 이 테이블을 수정하지 않는다.
- 표시명은 AppCatalogPort로 조회하며 AppRule.label은 저장 경계에서 null일 수 있다. 표시명 변경을 규칙 변경으로 세지 않는다.

### 4.3 keyword_rules

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| owner_uid | TEXT | 불가 | 복합 PK·FK | 소유 UID |
| keyword_id | TEXT | 불가 | 복합 PK | 새로 생성한 내부 ID |
| phrase | TEXT | 불가 | 앞뒤 공백 제거·빈 값 불가 | 저장·표시·일치 문구 |
| normalized_phrase | TEXT | 불가 | 소유자 내 UNIQUE | 중복 판정 문구 |
| direction | TEXT | 불가 | INCREASE | INCREASE·DECREASE |
| enabled | INTEGER | 불가 | 1, 0/1 | 활성 상태 |

PK는 (owner_uid, keyword_id), 고유 인덱스는 (owner_uid, normalized_phrase)다.

- phrase는 앞뒤 공백만 제거해 표시 대소문자를 보존한다. normalized_phrase는 이 문구의 영문 ASCII A~Z만 a~z로 변환한다. 내부 공백과 다른 문자는 유지하며 저장·수정·중복 검사·분석은 인터페이스 설계의 공통 문구 함수를 사용한다.
- 내부 공백을 합치거나 동의어·정규식으로 확장하지 않는다.
- 방향·활성 여부와 무관하게 같은 정규화 문구는 중복이다.
- 같은 항목 수정은 자신을 중복 대상으로 보지 않는다.
- 새 등록은 INSERT, 편집은 해당 ID의 UPDATE다. 편집 대상이 없으면 새로 생성하지 않는다.
- 목록 기본 정렬은 normalized_phrase, keyword_id 오름차순으로 고정한다.
- 키워드 변경과 rules_revision 증가는 같은 트랜잭션이다.

### 4.4 notification_records: 출처와 내용

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| owner_uid | TEXT | 불가 | 복합 PK·FK | 수집 당시 UID |
| record_id | TEXT | 불가 | 복합 PK, 새 UUID 등 | 내부 기록 ID |
| system_notification_key | TEXT | 불가 | UNIQUE 아님 | 관측한 시스템 알림 키 |
| package_name | TEXT | 불가 | 빈 값 불가 | 출처 앱 |
| app_label | TEXT | 허용 | NULL | 관측 당시 확인한 표시명 |
| title | TEXT | 허용 | NULL | 제공된 제목 |
| body | TEXT | 허용 | NULL | 제공된 본문 |
| notification_category | TEXT | 허용 | NULL | 발신 앱이 제공한 Notification.category 원값 |
| first_observed_at | INTEGER | 불가 | 생성 시각 | 최초 관측 |
| last_content_updated_at | INTEGER | 불가 | 생성 시 최초 관측과 같음 | 최근 내용 변경 관측 |
| content_version | INTEGER | 불가 | 1, 1 이상 | 분석 입력 내용 버전 |
| is_group_summary | INTEGER | 불가 | 0, 0/1 | 그룹 요약 여부 |
| is_ongoing | INTEGER | 불가 | 0, 0/1 | 지속 알림 여부 |

PK는 (owner_uid, record_id)다.

- 같은 시스템 키가 다른 구간·생명주기에 재사용될 수 있으므로 키에 UNIQUE를 걸지 않는다.
- 수집 구간을 넘는 자동 병합은 하지 않는다. 같은 내용이라는 이유로 합치지 않는다.
- 제목·본문·notification_category·자동 분석 대상 여부가 실제로 달라질 때 content_version을 증가시킨다. 분류만 달라져도 자동 결과를 무효화한다.
- 제공되지 않은 분류는 NULL, 알 수 없는 분류는 제공된 값을 보존하고 점수 기여 0으로 처리한다. 표시용 NONE 같은 값을 저장하지 않는다.
- 동일 스냅샷 재전달은 버전·최초 관측 시각·기록 수를 바꾸지 않는다.
- 표시명만 갱신한 경우에는 분석을 무효화하지 않는다.
- is_group_summary와 is_ongoing이 모두 참이어도 제외 기록 한 건으로 센다.

### 4.5 notification_records: 자동 분석과 사용자 판정

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| analysis_status | TEXT | 불가 | WAITING 또는 EXCLUDED | WAITING·RUNNING·COMPLETED·FAILED·EXCLUDED |
| analysis_generation | INTEGER | 불가 | 0, 0 이상 | 분석 시작·무효화의 세대 |
| analysis_content_version | INTEGER | 허용 | NULL | 완료 결과가 분석한 내용 버전 |
| analysis_rules_revision | INTEGER | 허용 | NULL | 분석 입력에 고정한 사용자 규칙 스냅샷 버전 |
| analysis_algorithm_version | TEXT | 허용 | NULL | 사용한 점수 규칙 버전 |
| analysis_decision_rule | TEXT | 허용 | NULL | DB 내부의 SCORED 또는 AD_LABEL. 공개 모델 필드가 아님 |
| analysis_score | INTEGER | 허용 | NULL 또는 0~100 | SCORED의 계산값. AD_LABEL은 계산하지 않아 NULL |
| auto_importance | TEXT | 허용 | NULL | IMPORTANT·NORMAL·REVIEW |
| analysis_app_importance | TEXT | 허용 | NULL | 완료 결과의 원래 입력 앱 중요도 LOW·NORMAL·HIGH. 광고에도 보존 |
| analysis_reason_json | TEXT | 허용 | NULL | 당시 판단 근거 스냅샷 |
| analysis_error_code | TEXT | 허용 | NULL | 제어된 오류 분류 |
| user_importance | TEXT | 허용 | NULL | IMPORTANT·NORMAL, NULL은 지정 없음 |

분석 근거 JSON은 공통 AnalysisReasons의 단일 formatVersion=2 형식이다. baseScore, scoring(keywordPoints·appPoints·categoryPoints), appContribution·increaseContribution·decreaseContribution·categoryContribution, category, matchedKeywords, exceptionReasons를 보존한다. 각 일치 키워드는 keywordId·phrase·direction을 가진다.

AD_LABEL은 exceptionReasons={AD_LABEL}·기여값 모두 0·matchedKeywords 빈 목록을 저장한다. baseScore=30과 당시 scoring·category는 입력 기준으로 남기며 광고 점수를 계산한 것으로 해석하지 않는다. analysis_app_importance도 원래 AnalysisInput.appImportance를 보존하는 스냅샷이다. 상세는 광고 사유만 표시하며 점수 합계·미적용 기여를 표시하지 않는다.

전체 원문·전체 키워드 목록을 중복 저장하지 않는다. 키워드 ID는 참고값이며 FK로 연결하지 않는다. analysis_decision_rule은 exceptionReasons에 AD_LABEL이 있으면 AD_LABEL, 없으면 SCORED로 저장 경계에서 결정한다. 별도 공개 decisionRule이나 근거 하위 타입을 요구하지 않는다. Kotlin codec에서 구문·형식 버전·공통 필수값·예외 사유와 판정/점수의 일치를 검증하고 손상을 일반·0점·빈 근거로 대체하지 않는다.

상태별 저장 불변식:

| 상태 | 자동 결과 | 오류 코드 |
| --- | --- | --- |
| WAITING·RUNNING | 점수·판정·결과 버전·근거 등 완료 결과 필드 NULL | NULL |
| COMPLETED | 현재 내용 버전·규칙/알고리즘 버전·판정 방식·판정·근거 채움. 아래 방식별 제약 적용 | NULL |
| FAILED | 완료 결과 필드 NULL | 제어된 오류 코드 |
| EXCLUDED | 완료 결과 필드 NULL | NULL |

완료 방식별 제약:

| DB 내부 방식 | 점수 | 자동 판정 | 입력 앱 중요도·근거 |
| --- | --- | --- | --- |
| SCORED | 0~100 필수 | IMPORTANT·NORMAL·REVIEW | 입력 앱 중요도 필수, 세 점수와 실제 기여·예외를 검증 |
| AD_LABEL | NULL | NORMAL만 허용 | 입력 앱 중요도 필수, 단일 근거 형식의 광고 사유·0 기여·당시 설정 검증 |

제외 유형을 먼저 처리하고 나머지 알림에서 제목 또는 본문 trim 후 '(광고)' 시작이면 AD_LABEL이다. 광고에 참고 점수 계산이나 임의의 0점을 요구하지 않는다. 두 방식 모두 정상 완료이며 광고를 실패·미분류·분석 제외로 저장하지 않는다. 입력 스냅샷 확보 실패는 기존 FAILED/저장소 오류 정책을 따른다.

- 사용자 판정은 위 상태와 독립적이다. 자동 결과 갱신 시 이 열을 쓰지 않는다.
- 실패 코드는 설정 조회 실패·분석 실패·실행 중단 등의 분류만 저장한다. 원문·SQL·토큰이 섞인 원시 예외 메시지를 저장하지 않는다.
- 내용 변경 시 완료 결과를 지우고 WAITING 또는 EXCLUDED로 전환한다. 이전 자동 중요 이력은 저장하지 않는다.
- 분석 시작마다 generation을 증가시킨다. 같은 내용 버전의 재시도도 이전 시도와 구분한다.

### 4.6 notification_records: 제거와 경과 시간

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| removed_observed_at | INTEGER | 허용 | NULL | 최초 유효 제거 관측 시각 |
| removal_reason | INTEGER | 허용 | NULL | OS가 제공한 제거 사유 |
| removal_elapsed_ms | INTEGER | 허용 | NULL 또는 0 이상 | 최초 관측부터 최초 유효 제거까지 같은 구간에서 측정한 경과 시간 |

- 제거 시각과 사유는 함께 NULL이거나 함께 채워진다.
- 최초 유효 제거만 반영한다. 이후 중복 이벤트는 덮어쓰지 않는다.
- 반응 상태는 removal_reason에서 계산한다. 중복 상태 열을 저장하지 않는다.
- 클릭·사용자 삭제·기타 제거 모두 같은 연속 구간의 유효한 단조 시각으로 제거 경과 시간을 측정한다. 측정은 필수 기능이며 연속성·시작값·유효성을 확인하지 못하면 NULL이다.
- NULL은 시간 모름이다. 이를 0초로 바꾸거나 C·D·O의 반응 건수에서 제외하지 않는다. 평균 표시만 선택 기능이다.
- 최초 게시 접수와 제거 접수의 elapsedRealtime 계열 값을 사용하고 DB 작업 완료 시각을 종료값으로 쓰지 않는다. 최초·제거 epoch 날짜 시각을 단순히 빼서 경과 시간을 만들지 않는다. 같은 내용 갱신은 최초 단조 시작값을 재설정하지 않는다.
- 지속적인 활성 여부를 저장한 불리언은 두지 않는다. 제거 미관측은 현재 활성의 증거가 아니다.

## 5. 관계와 인덱스

### 5.1 외래 키

네 자식 테이블의 owner_uid는 user_preferences.owner_uid를 참조한다. ON DELETE RESTRICT, ON UPDATE NO ACTION을 사용하며 UID는 수정하지 않는다.

전체 기록 삭제는 notification_records만 삭제한다. 부모 설정 행을 지워 연쇄 삭제시키는 방식은 사용하지 않는다. 계정의 로컬 데이터 전체 삭제는 선택 기능이며 별도 동작으로 설계한다.

RESTRICT는 자식이 있는 부모 삭제를 막는 제약이다. 앱의 UID별 조회·쓰기 검사를 대신하지 않는다. [SQLite 외래 키 문서](https://www.sqlite.org/foreignkeys.html)

알림은 앱 설정 행이 없어도 존재할 수 있으므로 package_name에는 FK를 두지 않는다. 키워드를 삭제해도 과거 분석 근거는 유지한다.

### 5.2 기본 인덱스

| 대상 | 열 | 목적 |
| --- | --- | --- |
| notification_records | owner_uid, first_observed_at, record_id | 계정·기간 목록과 집계 |
| notification_records | owner_uid, package_name, first_observed_at, record_id | 앱별 조회·집계 |
| keyword_rules | owner_uid, normalized_phrase, UNIQUE | 중복 차단 |
| 각 복합 PK | 해당 키 | 소유자와 내부 ID로 대상 확인 |

목록 정렬은 first_observed_at DESC, record_id ASC다. 시스템 알림 키·제목·본문에는 중복 금지 인덱스를 만들지 않는다. 기본 검색에 FTS 테이블을 추가하지 않는다.

## 6. 공통 조회 뷰

notification_projection을 읽기 전용 뷰로 정의한다. 원본 열과 아래 계산값을 제공한다. 모든 UI 목록·집계가 같은 계산을 사용한다.

| 계산값 | 정의 |
| --- | --- |
| is_excluded | 그룹 요약 또는 지속 알림이면 1 |
| has_valid_auto_analysis | 제외 유형 아님, COMPLETED, 결과 내용 버전 일치, 필수 결과 필드 유효 |
| effective_importance | 사용자 판정이 있으면 그 값, 없으면 유효 자동 판정, 아니면 NULL |
| reaction_state | 제거 미관측·CLICK·DISMISSED·OTHER |
| has_valid_removal_elapsed | 유효 제거 관측과 0 이상 removal_elapsed_ms가 존재 |

effective_importance의 사용자 우선순위는 유형 제외보다 먼저 적용한다. 따라서 제외 유형도 수동 중요라면 전체 보관함에 들어간다.

유효 자동 판정은 비제외·COMPLETED·현재 content_version 일치, analysis_rules_revision>=0, 허용 입력 앱 중요도, 비어 있지 않은 algorithm version·근거, 오류 코드 NULL을 공통 조건으로 한다. 추가로 SCORED는 0~100 점수·허용 자동 판정이 필요하고, AD_LABEL은 점수 NULL·자동 NORMAL이어야 한다. 필수값 누락·알 수 없는 내부 방식은 flag 0이며 flag 자체는 NULL이 아니다. 현재 사용자 규칙 버전과의 일치를 새 조건으로 추가하지 않는다.

View는 JSON의 존재만 검사한다. JSON 의미·AD_LABEL 사유와 내부 방식의 일치는 codec과 저장/읽기 경계에서 검증하며 손상 시 해당 요청을 데이터 오류로 처리한다. 점수가 NULL인 정상 AD_LABEL을 미분류로 취급하지 않는다.

처리 방식 10종과 현재 활성 여부는 DB View의 영속 열로 만들지 않는다. 반응·기간·판정의 고정 계산은 이 View를 사용하고, 실행 중 관측을 결합하는 기준은 9.4절을 따른다.

뷰에 UID를 고정하지 않는다. 각 조회는 반드시 owner_uid 조건을 추가한다. 뷰를 계정 격리 장치로 오해하지 않는다.

Room 뷰는 SELECT에 사용하고 쓰기는 원본 테이블에 수행한다. [Room 뷰 문서](https://developer.android.com/training/data-storage/room/creating-views)

### 6.1 반응 계산

| 조건 | reaction_state |
| --- | --- |
| 유효한 제거 관측 없음 | UNOBSERVED |
| REASON_CLICK | CLICK |
| REASON_CANCEL·REASON_CANCEL_ALL | DISMISSED |
| 그 밖의 제거 사유 | OTHER |

사유가 제공된 다른 정숫값은 OTHER다. 앱 자동 취소를 미관측이나 분모 제외로 처리하지 않는다.

### 6.2 주요 조회

| 조회 | 필수 조건 |
| --- | --- |
| 전체 기록 | UID, 선택 기간·유형·앱·판정·검색 |
| 중요 보관함 A | UID, 선택 기간, effective_importance=IMPORTANT, 전체 유형 |
| 확인 필요 | UID, 선택 기간, effective_importance=REVIEW |
| 기본 중요 I | UID, 선택 기간, is_excluded=0, effective_importance=IMPORTANT |
| 미분류 U | UID, 선택 기간, is_excluded=0, effective_importance IS NULL |
| 최근 중요 | 전체 기간 A 조건, 관측 시각 최신순, 최대 5 |
| 키워드 카드 | 해당 UID의 전체 키워드 수, 비활성 포함 |

기간 경계는 앱이 현재 시간대의 날짜로 계산한 epoch 밀리초를 바인딩한다. 시작 이상·끝 미만을 사용한다. 전체 기간은 시간 조건을 생략한다. DB의 현재 시각으로 화면마다 다른 경계를 계산하지 않는다.

검색은 앱 표시명·제목·본문의 단순 포함 검색이다. LIKE 사용 시 !, %, _를 이스케이프하고 ESCAPE '!'를 사용해 검색어를 와일드카드로 해석하지 않는다. 영문 대소문자 무시 기준을 유지하고 빈 검색어는 검색 조건을 생략한다. [SQLite LIKE·ESCAPE 문서](https://www.sqlite.org/lang_expr.html)

## 7. 쓰기와 트랜잭션

### 7.1 쓰기 조정 원칙

로컬 변경은 UID·원래 기록·접수 순서를 묶는 하나의 논리 쓰기 조정 경로를 사용한다. 큐 등록과 활성 연결·삭제 장벽 같은 실행 중 상태 변경은 같은 짧은 동기 접수 구역에서 결정한다. DB 트랜잭션이나 코루틴 시작 순서만으로 콜백 접수 순서가 보장된다고 가정하지 않는다.

규칙·점수 Repository도 실제 쓰기 진입에서 이 조정 경로를 사용한다. Repository별 Mutex·앱 범위 코루틴만으로 전체 순서와 큐 접수 실패를 보장하지 않는다. 공개 메서드는 유지하고 동기 접수 시 현재 인증 문맥·사용자 공간 준비를 검증한다. Store의 ownerUid 인자는 데이터 범위이며 현재 contextId 검증을 대신하지 않는다. 상세 계약은 [인터페이스 설계 3.4절](./NotificationInsight-interface-design.md#34-명령-접수와-큐-실패)을 따른다.

1. 문맥·입력을 검증하고 유한한 큐 공간을 예약한다. 일반 명령은 예약 성공 시 접수 번호와 원래 대상을 확정한다. 번호·시각을 나중에 새 UID·활성 기록으로 다시 해석하지 않는다.
2. 큐 공간 예약과 명령 등록이 성공한 경우에만 활성 연결 생성/종료·삭제 억제·장벽을 적용한다. 실패한 일반 명령은 이런 효과 없이 실패 결과를 반환한다.
3. 유효한 중지·로그아웃은 예외다. 큐 공간과 무관하게 먼저 제어 요청 순서를 갱신하고 OFF·접수 차단·구간 종료를 적용한다. 후속 DB 저장을 접수하지 못해도 보호 효과를 유지한다.
4. 조정기는 접수된 로컬 쓰기를 순서대로 실행한다. 삭제 전 접수한 최초 INSERT는 삭제 전에 완료하거나 명시적으로 취소한다. 같은 기록의 게시·갱신·제거·삭제를 비동기 실행 순서나 관측 시각 정렬로 뒤집지 않는다.
5. 분석 계산·인증·네트워크는 이 경로와 DB 트랜잭션 밖에서 수행한다. 분석 결과 반영은 계산 완료 후 같은 조정 경로로 다시 접수하고 버전·generation을 검사한다.

| 실패 지점 | 저장·현재 실행의 처리 |
| --- | --- |
| 일반 명령의 큐 예약 실패·닫힘 | 실패 티켓 반환, DB 변경·활성 연결·삭제 억제·장벽 없음 |
| 중지의 OFF 저장 접수 실패 | 현재 OFF·차단 유지, STOP 실패 요청 ID로 저장 오류·재시도 제공 |
| 수집 이벤트의 큐 예약 실패 | 해당 이벤트의 신규 연결·제거 확정·DB 변경 없음. 새 접수 차단·구간 종료·새 blockId 오류 공개. 기존 연결은 오류에 따른 구간 수명 종료로 폐기 |
| 접수 뒤 개별 DB 작업 실패 | 커밋되지 않은 트랜잭션 롤백, 해당 결과 실패 통지. 최초 INSERT 실패의 종속 UPDATE는 새 INSERT로 바꾸지 않음 |
| 작업자 종료·큐 폐쇄 | 새 접수 차단. 아직 끝나지 않은 명령 티켓을 실패로 종료하고 미완료 수집 이벤트도 수집 오류로 공개. 이미 커밋한 데이터는 보존 |

DB 커밋 여부를 확인하지 못한 실패는 성공·확정 롤백으로 추정하지 않는다. 현재 데이터를 다시 조회한 뒤 재시도하며 신규 생성·이벤트를 자동 재전송하지 않는다. 접수된 삭제의 지연 쓰기 보호는 관련 작업의 완료·취소가 정리되기 전에 해제하지 않는다. 실패 처리에서도 더 최신 명령의 연결·보호 상태를 덮어쓰지 않는다.

정상 작업자가 살아 있고 큐 포화만 발생했다면 이미 접수한 작업은 기존 순서로 처리한다. 작업자 자체가 종료됐다면 남은 작업을 조용히 폐기하거나 티켓을 미완료로 방치하지 않는다. 프로세스 종료 이후의 큐 복구·정확히 한 번 처리는 제공하지 않는다.

큐는 용량을 명시하고 실패를 관측하는 방식으로 구현한다. 이벤트·명령을 DROP_OLDEST·DROP_LATEST·CONFLATED 방식으로 유실시키지 않는다. 상세 결과 계약은 [연결 인터페이스 3.4절](./NotificationInsight-interface-design.md#34-명령-접수와-큐-실패)을 따른다.

여러 저장·조회 작업의 원자성에는 Room 트랜잭션을 사용한다. [Room 트랜잭션 문서](https://developer.android.com/reference/androidx/room/RoomDatabaseKt)

### 7.2 주요 원자 작업

| 작업 | 한 트랜잭션에서 수행 |
| --- | --- |
| 사용자 공간 준비 | 부모 행 없을 때 기본 생성, 기존 값 유지 |
| 새 프로세스 수집 초기화 | PROCESS_RESTORE는 UID 설정·재개 보호 기록 검증 후 조건부 복원. 직접 인증은 OFF 부분 갱신·재개 차단, 규칙·기록 유지 |
| 키워드 등록·수정·삭제·활성 | 해당 변경 + rules_revision 증가 |
| 앱 중요도 변경·초기화 | app_importance의 대상 행 저장/삭제 + 실제 변경 시 rules_revision 증가. 수집 선택 보존 |
| 판정 기준 점수 저장·기본 복원 | 세 점수 검증·부분 열 변경 + 실제 변경 시 rules_revision 한 번 증가 |
| 수집 앱 선택 저장 | 선택 변경 + 마지막 앱 해제 시 collection_requested=0·control_revision 증가 |
| 시작·중지 설정 | 최신 명령 확인 + collection_requested·control_revision 갱신 |
| 내용 변경 | 현재 내용 확인 + version 증가 + 자동 결과 삭제 + 분석 상태·generation 무효화 |
| 분석 시작 | 현재 스냅샷 읽기 + RUNNING·generation 갱신 |
| 분석 완료·실패 | 존재·소유·내용 버전·generation 검사 + 해당 결과 열만 갱신 |
| 수동 판정 | 해당 UID·recordId의 user_importance만 갱신 |
| 제거 관측 | 최초 제거 여부 확인 + 사유·관측 시각·removal_elapsed_ms 동시 저장 |
| 개별·전체 기록 삭제 | 정확한 UID 범위 DELETE. 설정·규칙 유지 |

변화가 없는 동일 설정 저장은 규칙 버전을 불필요하게 늘리지 않는다. 수정 대상이 없거나 소유자가 다르면 대상 없음으로 반환하고 새로 생성하지 않는다.

### 7.3 신규·갱신·삭제

1. 허용된 게시 이벤트에서 메모리의 현재 활성 연결을 확인한다.
2. 연결이 없으면 큐 공간 예약·접수 번호 확보와 함께 새 recordId의 최초 INSERT와 활성 연결을 등록한다. 접수 실패 시 활성 연결을 남기지 않는다.
3. 연결이 있으면 해당 recordId의 기존 내용만 갱신한다.
4. UPDATE 대상이 없어도 INSERT로 전환하지 않는다.
5. 최초 INSERT 실패 시 해당 연결을 무효화하고 저장 오류로 수집을 차단한다.

notification_records에 범용 INSERT OR REPLACE·삭제 시 복원하는 UPSERT를 사용하지 않는다. 부분 결과의 오래된 전체 행 저장으로 사용자 판정·반응을 덮어쓰지 않는다.

개별 삭제의 키 억제는 현재 활성 연결이 삭제 대상 recordId를 가리킬 때만 적용한다. 같은 시스템 키로 이미 다른 기록이 활성화됐다면 그 기록을 억제하지 않는다.

전체 삭제 시 현재 UID의 활성 키를 현재 구간에서 억제한다. 삭제 전 접수 작업이 뒤늦게 INSERT되지 않도록 쓰기 순서를 지키고, 삭제 뒤 새 키의 이벤트는 계속 받을 수 있다. 다른 UID·설정·키워드를 삭제하지 않는다.

### 7.3.1 실제 제거 관측에 따른 삭제 억제 해제

구간 내 개별 억제 해제는 실제 onNotificationRemoved 관측으로만 수행한다. 현재 UID·수집 구간·시스템 키가 억제 항목과 일치해야 한다.

처리 순서는 다음과 같다.

1. 현재 수집 조건과 이벤트 문맥을 확인한다. 중단·다른 UID·과거 구간의 지연 이벤트를 현재 구간에 적용하지 않는다.
2. 활성 기록·DB 행 조회보다 먼저 해당 구간의 억제 항목을 검사한다.
3. 일치하는 억제 항목이 있으면 그 항목만 메모리에서 해제한다. 원문 행은 이미 삭제됐으므로 제거 사유·반응을 저장하거나 기록을 INSERT하지 않는다.
4. 이후 같은 키의 새 게시가 들어오면 새 recordId를 할당해 정상 수집할 수 있다. 삭제된 recordId를 재사용하지 않는다.
5. 억제 항목이 없을 때만 정상 활성 기록에 최초 제거를 반영하는 경로로 진행한다.

제거·게시 처리는 접수 순서를 유지한다. 억제 키 해제와 삭제된 recordId의 지연 작업 무효화는 별개이며, 키가 해제돼도 이전 쓰기를 되살리지 않는다.

억제 중인 게시·내용 갱신, 시간 경과, 분석 완료, 로컬 삭제 성공은 해제 조건이 아니다. DB에 원문 행이 없다는 이유로 실제 제거 처리를 건너뛰지도 않는다.

수집 구간 종료 시 전체 억제 상태를 폐기하는 것은 구간 수명 종료다. 실제 제거를 관측한 것으로 기록하지 않으며 영속 억제로 확장하지 않는다.

### 7.4 분석 스냅샷과 결과 저장

분석 시작 트랜잭션에서 기록 존재·소유자·분석 대상 여부를 확인한 뒤 현재 내용(알림 분류 포함)·user_preferences의 rules_revision/세 점수·app_importance의 해당 앱 중요도·keyword_rules의 활성 키워드를 함께 읽는다. 제외 유형은 RUNNING으로 바꾸거나 계산 작업을 시작하지 않는다. 정상적인 앱 미설정은 NORMAL, 키워드 0건은 빈 목록, 세 점수 모두 NULL은 DEFAULT다. 부모 행 준비 실패·부분 NULL·읽기 실패를 정상 미설정으로 대체하지 않는다. 읽기 실패로 트랜잭션이 롤백되면 점수·판정을 만들지 않고 오류를 전달한다.

스냅샷 확보 전 실패는 실제 계산 작업의 실패와 구분한다. DB 쓰기가 가능하면 확인한 UID·기록·내용 버전·세대가 그대로인 경우에만 FAILED로 전환한다. DB 자체를 읽거나 쓸 수 없으면 상태 저장에 성공했다고 가정하지 않고 화면에 저장소 오류·재시도를 제공한다.

분석 세대를 증가시켜 RUNNING으로 만든 뒤 스냅샷을 반환한다. 설정이 나중에 바뀌어도 이 작업은 고정한 값으로 계산한다.

AnalysisRunner는 이 원래 AnalysisInput을 보존하고 내부 applyAnalysis(input, output)에 전달한다. 결과 저장 시 규칙 버전·앱 중요도를 현재 테이블에서 다시 읽지 않는다. UI용 RuleCatalog나 서로 다른 규칙/점수 Flow를 합친 값은 이 입력의 대체물이 아니다. 공개 ImportanceAnalyzer와 AnalysisOutput의 형식은 유지한다.

완료 반영의 핵심 조건은 다음과 같다. 실제 열 목록은 구현에서 확정한다.

```sql
UPDATE notification_records
SET analysis_status = 'COMPLETED',
    analysis_content_version = :expectedContentVersion,
    analysis_rules_revision = :rulesRevision,
    analysis_algorithm_version = :algorithmVersion,
    analysis_decision_rule = :decisionRule,
    analysis_score = :score,
    auto_importance = :importance,
    analysis_app_importance = :appImportanceUsed,
    analysis_reason_json = :reasonJson,
    analysis_error_code = NULL
WHERE owner_uid = :ownerUid
  AND record_id = :recordId
  AND content_version = :expectedContentVersion
  AND analysis_generation = :expectedGeneration
  AND analysis_status = 'RUNNING'
  AND is_group_summary = 0
  AND is_ongoing = 0;
```

- 반영 전 원래 AnalysisInput과 output의 알고리즘 버전·근거·scoring·category·예외 사유를 검증한다. AD_LABEL은 해당 입력의 광고 시작 조건과 일치해야 하며 점수 NULL·NORMAL·0 기여를 요구한다. 내부 decisionRule은 검증한 예외 사유에서 결정한다. appImportanceUsed와 규칙 버전 등 결과 메타데이터는 현재 설정을 다시 읽지 않고 시작 입력에서 가져온다.
- 갱신 건수가 0이면 오래된 작업·삭제·상태 변경으로 보고 결과를 버린다. 새 기록으로 저장하지 않는다.
- 실패 반영도 같은 버전·세대 조건을 사용한다. 오래된 실패가 새 성공을 덮어쓰지 않는다.
- rules_revision이 현재와 달라도 시작 당시 스냅샷 결과는 허용한다. 설정 변경만으로 진행 작업을 무효화하지 않는 정책이다.
- 결과 UPDATE는 user_importance·제거 사유·관측 시각을 바꾸지 않는다.

### 7.5 분석 중단 상태 처리

현재 UID의 초기화는 새 분석 작업을 시작하기 전에 한 번 직렬화해 수행한다.

- 남아 있는 RUNNING은 generation을 증가시키고 FAILED·실행 중단 코드로 바꾼다. 유효하지 않은 완료 결과는 비운다.
- WAITING은 현재 계정의 분석 큐에 등록할 수 있다.
- FAILED는 실패 상태·재시도를 제공한다. 로그인만으로 모든 실패 기록을 무조건 재분석하지 않는다.
- 다른 UID의 행은 처리하지 않는다.
- 이전 작업이 뒤늦게 완료돼도 세대 조건으로 거부한다.

이는 이미 저장한 내용의 처리 상태 정리다. OS 활성 알림·삭제 기록·이전 자동 중요 보관 이력을 복구하는 기능이 아니다.

## 8. 수집 제어와 메모리 경계

### 8.1 런타임 상태

| 상태 | 역할 |
| --- | --- |
| 현재 UID·수집 구간 식별 | 이벤트의 소유·연속 구간 확인 |
| 활성 키 → recordId | 같은 구간의 갱신·제거 연결 |
| 억제 키 집합 | 삭제한 활성 알림의 같은 구간 재등장 차단 |
| 최신 제어 요청 식별 | 늦은 시작이 최신 중지를 되돌리지 못하게 함 |
| 현재 시작 의사 | 가장 최근 사용자 선택, DB 저장 대기·실패와 구분 |
| 기동 초기화 완료 | UID 설정·진입 이유별 준비·보호 기록/환경 확인의 완료 여부. 완료 전 시작·자동 수집 차단 |
| 저장 오류 차단 | 원문 저장·수집 큐 실패 후 자동 재개 방지 |
| 제어 설정 저장 오류 | 시작 실패·중지 저장 실패의 안내와 재시도 구분 |
| 경과 시간 시작값 | 현재 활성 기록의 최초 관측 단조 시각. 갱신으로 재설정하지 않음 |
| 활성 관측 revision | UID·구간·선택·연결·활성 매핑 변화에 따라 증가. 느린 라이브 조회의 적용 조건 |

연결 단절·구간 종료 후 활성 키·억제 상태를 DB에서 복원하지 않는다. 이미 접수한 쓰기의 취소·삭제 보호는 해당 작업이 끝날 때까지 유지하며 구간 종료를 이유로 안전 검사를 먼저 해제하지 않는다.

### 8.2 사용자 중지와 저장 오류

DB의 collection_requested는 **마지막 저장 성공 값**이다. 현재 실행의 즉시 중지 여부를 DB 재조회 결과 하나로 되돌리지 않는다.

- 중지는 먼저 접수를 차단하고 현재 의사를 OFF로 바꾼다. 그다음 OFF 저장을 요청한다.
- 중지 저장 실패 시 현재 실행은 계속 중지한다. 재시도는 현재 OFF 의사를 유지하며 BLOCK/DB OFF 저장만 수행한다.
- 중지 뒤 늦은 원문 저장 실패는 보조 오류로 남기고 주 상태를 오류에 의한 수집 시도 상태로 바꾸지 않는다.
- 원문 저장 오류 당시 의사가 ON이면 오류 차단 상태다. 재시도 성공·최신 의사·수집 조건을 모두 확인해야 재개한다.
- 연결 복귀·탭 이동·과거 시작 요청 완료로 오류 차단을 자동 해제하지 않는다.
- control_revision과 런타임 요청 순서를 함께 사용한다. DB 버전만으로 아직 저장되지 않은 최신 중지를 알아낼 수는 없다.
- 저장 오류 차단에는 실행 중 blockId를 부여한다. 복구 접수·완료의 블록이 모두 같을 때만 해제하며, 중간의 새 오류는 새 블록으로 유지한다.
- 중지 저장 재시도는 원래 실패 요청 ID와 현재 OFF 의사를 확인한다. 새 시작·다른 중지로 대체된 실패의 재시도는 DB·현재 제어 상태를 바꾸지 않는다.

DB OFF 저장이 실패하면 이전 ON이 남을 수 있다. 8.4절의 영속 BLOCK이 확정됐으면 다음 기동 재개를 차단한다. BLOCK 또는 DB OFF가 확정되기 전 프로세스 종료·양쪽 저장 실패에서는 현재 실행 중지만 보장하고 다음 기동의 중지 미보장 경고를 표시한다. DB ON만으로 안전 차단 성공을 추정하지 않는다.

### 8.3 제어값 저장

저장 오류 복구의 쓰기 확인은 같은 UID의 기존 사용자 행을 한 트랜잭션에서 검증한 뒤, 현재 control_revision 조건으로 collection_requested와 control_revision을 동일한 값으로 UPDATE해 수행한다. 영향 행 1개와 커밋 성공을 확인한다. 설정·선택·규칙·기록·버전 값은 바꾸지 않으며 새 부모나 테스트 기록을 삽입하지 않는다. 읽기만 가능한 DB를 정상 쓰기 경로로 오인하지 않는다. SQL 실패는 롤백 후 조정 경계에서 오류로 변환한다. 이 확인은 실패한 알림 쓰기의 재전송이나 이전 커밋 여부 확정을 뜻하지 않는다.

시작은 큐 공간 예약에 성공한 접수 지점에서 최신 제어 요청을 갱신한다. 유효한 중지는 저장 접수 성공 여부와 무관하게 즉시 최신 제어 요청·OFF·차단을 적용한다. 오래된 시작 명령은 저장 전 최신 여부를 확인해 생략하고, 완료 후에도 현재 의사·화면을 바꾸지 않는다. 이미 실행 중인 과거 ON 저장이 먼저 커밋돼도 현재 의사를 다시 켜지 않으며 뒤따르는 최신 OFF 저장은 기존 순서대로 처리한다.

DB 갱신은 읽은 control_revision에 대한 조건부 UPDATE와 증가를 사용한다. 충돌 시 최신 명령만 재조회·재시도한다. 키워드·앱 중요도 저장이 오래된 user_preferences 전체 행으로 수집 의사를 덮어쓰지 않게 한다.

같은 프로세스의 화면 복귀·일시 재연결은 현재 의사·권한·연결·선택 앱·저장 오류를 재확인한다. 기존 UID의 새 프로세스는 8.4절의 조건부 복원을, 직접 로그인·가입·UID 전환·재로그인은 OFF와 사용자 시작을 따른다.

### 8.4 새 프로세스의 수집 초기화

모든 새 프로세스는 인증·설정 확인이 끝날 때까지 현재 수집 의사를 OFF로 두고 게시·갱신·제거 이벤트 접수를 차단한다. 이는 준비 중의 기본값이며 저장된 ON을 무조건 OFF로 덮어쓰라는 뜻이 아니다.

| 진입·조건 | 수집 정책 |
| --- | --- |
| PROCESS_RESTORE로 같은 UID 복원, 마지막 저장 의사 ON, 일치하는 유효 재개 허용 기록, 알림 접근 허용·선택 앱 존재·저장 준비 정상 | 사용자가 화면을 열지 않아도 조건 확인 후 새 수집 구간으로 자동 재개 |
| 저장 의사 OFF 또는 재개 차단 기록 | 중지 유지. 명시적 수집 시작 필요 |
| 직접 로그인·가입·UID 전환·로그아웃 후 재로그인 | 해당 UID를 OFF로 준비하고 재개를 차단. 명시적 수집 시작 필요 |
| 권한 회수·마지막 수집 앱 해제 | 현재 접수 즉시 차단·OFF 저장·재개 차단. 재허용·재선택만으로 시작하지 않음 |
| 설정/권한/재개 보호 기록 조회 실패·저장 경로 오류 | 접수 차단 및 오류 표시. 확인 실패를 ON·기본값·권한 거부로 확정하지 않음 |
| 보호 기록 없음·손상·지원하지 않는 형식·UID/제어 버전 불일치 | 자동 재개 금지. 기존 기록·규칙은 유지하고 정상 준비 뒤 명시적 시작으로 새 허용 기록을 생성 |

- 재개 허용은 현재 UID·collection_requested=ON·control_revision에 결합한다. 사용자 시작의 ON 커밋 및 최신 요청/문맥 검사가 성공한 뒤에만 허용 기록을 확정한다. ON을 유지하는 수집 앱 변경 등으로 제어 버전이 바뀌면 허용 기록도 현재 버전에 맞춰 확인한다. 키워드·앱 중요도·판정 점수 변경은 수집 의사를 바꾸지 않는다.
- 사용자 중지·로그아웃·권한 회수·마지막 앱 해제·저장/큐 오류 차단은 메모리 접수를 먼저 닫고 재개 차단 기록을 요청한다. DB OFF 저장이 실패해도 차단 기록이 확정됐으면 예전 ON으로 다음 프로세스를 재개하지 않는다. 차단 기록 또는 DB OFF 중 하나가 확정돼야 해당 UID의 다음 기동 자동 재개 차단이 영속적으로 확인된 것이다.
- 차단 기록과 DB OFF가 모두 확정되지 않았거나 그 전에 프로세스가 종료되면 다음 기동의 중지 유지까지 보장할 수 없다. 현재 실행의 중지는 유지하되 성공으로 표시하지 않고, '중지 상태를 저장하지 못했습니다. 다시 실행하면 수집이 재개될 수 있습니다. 다시 저장해 주세요.'라고 안내한다. 오래된 ON이나 허용 기록을 삭제했다고 추정하지 않는다.
- 수집 저장 오류의 재개 차단은 현재 오류 ID의 명시적 복구 또는 사용자 시작이 쓰기 가능·최신 의사·현재 문맥을 확인한 뒤에만 해제한다. 사용자 중지 뒤의 늦은 시작/복구 완료는 허용 기록을 다시 만들지 못한다. 화면 복귀·리스너 연결만으로 차단 기록을 해제하지 않는다.
- Application 소유의 단일 런타임을 화면 진입과 실제 리스너 기동에서 공통으로 준비한다. 서비스만 기동돼도 같은 인증·DB·보호 기록·큐를 사용하고, 준비 전 원문 읽기/저장은 차단한다. 서비스 기동 자체는 로그인이나 사용자 시작을 대신하지 않는다.
- 자동 재개는 새로 관측하는 이벤트부터 처리한다. 과거 활성 알림 일괄 편입·중단 구간 복원·이전 큐 재전송은 하지 않는다. 수집 구간 ID·활성 연결·삭제 억제·반응 시간 기준은 복원하지 않으며 기존 구간과 새 구간의 기록 정책을 따른다.
- 같은 인증 문맥의 화면 재생성·백그라운드 복귀·일시 재연결은 기동 준비를 반복하지 않는다. READY 중복은 현재 상태를 반환하고, PENDING은 BUSY, FAILED는 명시적 재시도만 처리한다. 준비 완료 직전에도 현재 UID·진입 이유·최신 중지/오류를 다시 검사한다.

인증 상태의 PROCESS_RESTORE와 직접 SIGN_IN·SIGN_UP·ACCOUNT_SWITCH를 구분한다. 같은 UID의 토큰 갱신은 기존 문맥을 유지한다. 프로세스 재시작은 로그아웃·기록 삭제가 아니며 재개 허용 기록이 없는 기존 설치도 수동 시작 후부터 이 정책을 사용한다.

**재개 보호 기록**은 알림 원문·구간·큐 복원을 위한 DB 테이블이 아니라 수집 제어의 작은 기기 전용 보조 기록이다. Room 5개 테이블·notification_projection·스키마 버전 1은 유지하며 notification_records의 열은 추가하지 않는다.

- ResumeGuardStore는 UID별 ALLOW/BLOCK 상태, 허용이 대응하는 controlRevision, 형식 버전과 제어 요청 순서 검증에 필요한 값만 보관한다. 알림 원문·비밀번호·인증 토큰을 넣지 않는다. 기기 백업/이전에서 제외하고 완료 여부를 확인할 수 있는 원자적 파일 교체 등으로 기록한다.
- ALLOW는 현재 UID의 DB ON과 같은 controlRevision을 확인해야 유효하다. 파일 없음·손상·읽기 실패·불일치에서는 자동 재개하지 않는다. BLOCK은 DB에 예전 ON이 남아 있어도 우선한다. 앱 전체의 마지막 계정 값 하나를 UID별 기록 대신 사용하지 않는다.
- 시작: 최신 요청에 대한 차단/준비 상태 → DB ON 커밋·현재 UID/요청 확인 → 같은 버전의 ALLOW 확정 → 현재 조건을 확인해 접수 허용. 허용 기록 저장 실패는 시작 성공이 아니며 접수를 열지 않는다.
- 중지: 접수를 즉시 닫고 현재 의사를 OFF로 전환 → 보호 기록 BLOCK 요청 → DB OFF 저장. 보호 기록 요청은 원문 쓰기 큐 예약 실패 때문에 생략하지 않는다. 실제 파일 I/O·DB·SDK 호출은 짧은 admissionLock 안에서 기다리지 않는다. 보호 기록 완료와 DB 제어 작업은 같은 UID/최신 제어 순서로 검증해 오래된 ALLOW가 최신 BLOCK을 덮어쓰지 못하게 한다.
- DB OFF만 확정됐으면 다음 기동은 DB OFF 때문에 중지다. BLOCK만 확정됐으면 DB ON이 남아 있어도 자동 재개하지 않는다. 두 저장이 모두 미확정이면 현재 메모리 중지와 별도로 다음 기동 중지 미보장 경고를 제공한다. 로그아웃도 원래 UID에 같은 보호를 적용하며 인증 종료 성공과 중지 DB 저장·보호 기록 성공 여부를 혼동하지 않는다.
- 저장/큐 오류는 BLOCK을 유지하고 원래 blockId의 명시적 복구만 최신 의사/문맥 확인 후 ALLOW를 다시 확정한다. 선택 앱 변경으로 ON을 유지할 때도 새 controlRevision의 허용 기록을 확정한다. 단순 Room 조회·DB 파일 재개방은 보호 기록이나 수집 의사를 바꾸지 않는다.
- 초기화 완료·blockId·실패 요청 ID·구간·허가·삭제 억제는 계속 메모리 상태다. 영속화하는 것은 오류 객체/원문/구간 이력이 아니라 자동 재개 허용/차단과 검증용 제어 메타데이터뿐이다.

직접 인증 또는 강제 OFF 준비에 쓰는 initializeCollectionOff는 부모 준비와 collection_requested=0 갱신을 같은 트랜잭션으로 처리한다. ON→OFF일 때만 control_revision을 증가시킨다. PROCESS_RESTORE의 조회 경로는 ensureUser/readSnapshot으로 기존 ON·버전을 보존하며, 해당 이유만으로 initializeCollectionOff를 호출하지 않는다.

### 8.4.1 재개 보호 기록의 파일 저장

AtomicFileResumeGuardStore는 applicationContext.noBackupFilesDir 아래 collection_resume/<SHA-256(uid)>.json 상대 경로를 사용한다. UID 원문을 파일명·로그에 넣지 않고 파일의 ownerUid를 현재 UID와 다시 비교한다. 본체·임시/백업 파일 모두 같은 앱 전용 비백업 디렉터리에 둔다. getNoBackupFilesDir는 자동 클라우드 백업 제외 경로를 제공하며 기기 이전 정책도 기존 T-21에서 함께 확인한다. [Android Context](https://developer.android.com/reference/android/content/Context#getNoBackupFilesDir())

| 필드 | 제약 |
| --- | --- |
| formatVersion | 최초 1. 미지원 버전은 자동 재개 불가 |
| ownerUid | 현재 인증 UID와 정확히 일치해야 함 |
| state | ALLOW 또는 BLOCK만 허용 |
| controlRevision | ALLOW일 때 0 이상 정수로 DB 제어 버전과 일치. BLOCK에서는 null |
| operationId | 해당 파일 쓰기 요청을 구분하는 비어 있지 않은 고유 값. 재읽기 때 같은 요청의 저장 결과인지 확인 |

파일은 최대 8 KiB의 UTF-8 JSON으로 제한한다. 필요한 필드 누락·잘못된 형식·잘림·과대 크기는 Invalid로 처리하고 자동 재개하지 않는다. 보조 파일이 존재한다는 이유로 직접 읽거나 수정하지 않고 AtomicFile.openRead로 읽는다. 파일 없음과 I/O 실패를 구분하며 기본 ALLOW를 생성하지 않는다.

Android AtomicFile의 startWrite/finishWrite/failWrite를 사용하고 어댑터 자체 Mutex로 모든 파일 접근을 보호한다. AtomicFile 자체는 스레드/프로세스 잠금을 제공하지 않는다. [Android AtomicFile](https://developer.android.com/reference/android/util/AtomicFile)

쓰기 성공은 write·flush·FileDescriptor.sync 이후 finishWrite를 거친 뒤 같은 Mutex 안에서 openRead로 다시 읽어 요청한 모든 필드와 operationId가 일치할 때만 Confirmed다. 실패 시 열린 스트림은 failWrite로 정리하고 이전 기록이 바뀌지 않았다고 추정하지 않는다. 취소/예외/재읽기 불일치도 저장 확정이 아니며 해당 제어 시도의 미확정 결과로 전달한다. 원시 내용·실제 UID·파일 경로를 오류/로그에 포함하지 않는다.

ALLOW는 DB의 같은 UID·ON·controlRevision과 조합해 읽는다. BLOCK에는 원문·앱 목록·키워드·시간 경과 상태·삭제 키를 복사하지 않는다. 기존 설치의 파일 없음은 중지로 처리하고 사용자의 정상 START 성공으로 첫 ALLOW를 생성한다. DB와 파일의 원자적 동시 커밋을 가정하지 않으며 명세 4.6의 부분 성공/모두 미확정 규칙을 적용한다.

## 9. 통계와 읽기 일관성

### 9.1 단일 기준

기간·UID·유형·최종 판정·반응은 notification_projection에서 계산한다.

| 지표 | 조회 조건 |
| --- | --- |
| T | 기간 내 해당 UID 전체 |
| X | is_excluded=1 |
| N | is_excluded=0 |
| I·G·R | N 중 effective_importance가 IMPORTANT·NORMAL·REVIEW |
| U | N 중 effective_importance IS NULL |
| A | T 중 effective_importance=IMPORTANT |
| C·D·O·M | N 중 reaction_state가 CLICK·DISMISSED·OTHER·UNOBSERVED |
| 키워드 카드 | 해당 UID 전체 키워드, enabled와 무관 |

항상 T=X+I+G+R+U, N=I+G+R+U, N=C+D+O+M이다. A는 별도 범위의 중요 수이며 이 합에 더하지 않는다. 앱 자동 취소는 O이며 N에 남는다.

빈 결과에서 SUM이 NULL을 반환하는 경우를 0으로 변환한다. 정상 빈 결과와 SQL·디코딩 실패는 구분한다.

판정·처리 방식 비율은 실수로 계산한다. 기본 분모는 N, 앱별 처리 방식의 분모는 해당 앱의 기본 건수다. 분모 0이면 분포는 0%와 대상 없음으로 표시한다. C/N을 클릭률·열람률로 표시하거나 하나의 대표 반응 비율로 축약하지 않는다.

### 9.2 같은 읽기 결과

- 날짜 경계·UID·선택 조건을 한 요청에서 고정한다.
- 요약·앱별·반응 집계를 여러 SELECT로 읽으면 같은 읽기 트랜잭션에서 묶어 반환한다.
- 따로 갱신되는 여러 Flow의 최근 값만 합쳐 한 스냅샷처럼 표시하지 않는다.
- 자동 분석·수동 판정·삭제에 따른 변경을 다시 읽되 이전 UID·기간 응답은 UI에 적용하지 않는다.
- 분석·복잡한 JSON 처리·화면 렌더링을 읽기 트랜잭션 안에서 기다리지 않는다.

앱별 건수 합은 N, 앱별 중요 합은 I다. 홈 오늘 A와 통계 I의 목록 조건은 따로 유지한다.

### 9.2.1 날짜 변경에 따른 조회 재구성

Room의 테이블 변경 관측과 별도로 CalendarRefreshSource를 기간 의존 조회의 입력으로 사용한다. DB 행 변경만 기다리면 새 날짜를 조회할 계기가 없으므로 날짜 갱신을 위한 더미 행·가짜 알림 저장을 만들지 않는다. Room의 관측 조회는 테이블 변경을 입력으로 재실행한다. [Room 비동기 조회 문서](https://developer.android.com/training/data-storage/room/async-queries)

1. 구독 시작·현지 날짜 경계·날짜/시각/시간대 변경·전경 또는 대상 화면 복귀에서 현재 날짜·시간대를 다시 읽는다.
2. Repository는 공개 queryId를 유지한 채 내부 readGeneration을 증가시키고 기존 기간 DAO 구독·진행 중 결과를 무효화한다.
3. 상대 기간과 새 달력 기준으로 시작 포함·끝 제외의 epoch 경계를 계산한다. 각 날짜의 해당 시간대 시작 시각을 사용하고 고정 24시간 밀리초를 더해 다음 날짜를 추정하지 않는다.
4. 새 경계를 바인딩한 DAO 조회를 재구성한다. 홈의 오늘/전체, 통계의 가치/앱/반응을 각각 같은 읽기 트랜잭션으로 묶는다.
5. 완료 시 contextId·queryId·달력 기준·내부 조회 세대가 여전히 현재와 같은 결과만 공개한다. 과거 범위의 성공·실패가 새 화면을 덮어쓰지 않는다.

실행 경로는 **CalendarRefreshSource → SummaryRepository/기간 목록 Repository → 새 기간 DAO 조회 → 단일 스냅샷 → 현재 화면**이다. DB 변경도 같은 내부 조회 세대 검사를 거쳐 다시 읽는다.

백그라운드에서 타이머가 지연되면 복귀/재구독 때 최신 기준으로 한 번 재계산한다. 새 범위가 실패하면 그 범위의 오류를 공개하며 이전 날짜 결과를 현재 0건·현재 집계로 표시하지 않는다. 전체 기간만 조회하는 목록은 날짜 경계만으로 시간 필터를 추가하지 않는다. 관측 시각·판정·반응 원본 행은 변경하지 않는다.

### 9.3 경과 시간과 선택 평균

제거된 기록은 removal_elapsed_ms를 사용한다. 미제거 기록의 현재 경과 시간은 같은 구간의 메모리 최초 단조 시각과 조회 시각으로 계산하며 DB에 매 순간 저장하지 않는다. 연속성 상실·재시작 후 시작값을 추정·복원하지 않는다. 시간 모름인 C·D도 기본 반응 집계에 남긴다.

선택 평균을 구현하면 처리 방식별 유효 표본 K·시간 모름 수·평균을 같은 조회 결과로 제공한다. 평균은 유효 경과 시간만으로 계산하고 K=0은 NULL·관측 없음이다. 시간 측정·처리 방식 분류의 필수 여부는 평균 표시 구현 여부에 의존하지 않는다.

### 9.4 처리 방식과 현재 활성 확인

조회 대상 N과 반응 C/D/O/M을 먼저 같은 DB 읽기 스냅샷에서 확정한다. 다음 분류는 같은 기준 시각·현재 구간 관측을 사용하며 합은 N, 각 앱별 합은 해당 앱의 기본 건수다.

| 반응 | ProcessingKind | 조건 |
| --- | --- | --- |
| C | CLICK_IMMEDIATE | 유효 경과 시간 180000ms 이하 |
| C | CLICK_LATER | 유효 경과 시간 180000ms 초과 |
| C | CLICK_TIME_UNKNOWN | 제거 시간 NULL |
| D | DISMISS_IMMEDIATE | 유효 경과 시간 180000ms 이하 |
| D | DISMISS_LATER | 유효 경과 시간 180000ms 초과 |
| D | DISMISS_TIME_UNKNOWN | 제거 시간 NULL |
| M | PENDING | 현재 구간의 활성 매핑·OS 존재·시작값이 유효하고 현재 경과 1800000ms 미만 |
| M | LONG_REMAINING | 위 조건에서 현재 경과 1800000ms 이상 |
| M | UNOBSERVED_UNKNOWN | 나머지. 화면의 '못 봄'이며 실제 미열람을 뜻하지 않음 |
| O | OTHER_REMOVED | 나머지 유효 제거. 리포트의 '기타 제거'에 포함하며 그룹 요약 취소는 기록·상세에서 실제 사유를 표시 |

현재 상태 확인은 연결된 리스너가 현재 UID·구간에서 추적한 키만 대상으로 수행한다. 오래된 DB 키를 재연결하거나 기존 OS 알림을 INSERT하지 않는다. 권한/연결 상실·중단·조회 실패·확인되지 않은 키는 M에서 UNOBSERVED_UNKNOWN이다. OS 목록 부재를 실제 제거 이벤트나 삭제 억제 해제로 처리하지 않는다.

Repository는 DB 조회·라이브 조회 전에 문맥/구간과 관측 revision을 고정하고, 결과 공개 전 다시 확인한다. 도중 관측 문맥이 바뀌면 해당 라이브 결과를 버린다. 현재 요청은 새 관측 기준으로 제한적으로 재조회할 수 있고, 확인되지 않은 M은 못 봄으로 반환한다. 실제 DB 읽기 실패는 0건·못 봄 분포로 숨기지 않는다. OS 조회·복잡한 JSON 검증은 DB 트랜잭션 밖에서 수행한다.

서로 다른 Flow의 최신 값을 임의로 합치지 않는다. 처리 기록·집계·오래 남은 목록은 같은 readAt과 단조 기준을 사용한다. LONG_REMAINING 목록은 유효 현재 경과 시간 내림차순, 동률은 first_observed_at·record_id 오름차순으로 최대 5건이다. 구독 시작·전경 복귀·관측 변경·현재 M의 30분 경계에서 새 읽기를 구성한다. 백그라운드 정확 실행은 요구하지 않고 복귀 시 재확인한다. 자정/시간대 갱신은 9.2.1절과 함께 적용한다.

활성 조회는 NotificationListenerService의 연결 확인 후 키별 조회를 사용한다. 경과 시간은 표시용 epoch가 아니라 깊은 절전을 포함하는 단조 시계를 사용한다. [활성 알림 API](https://developer.android.com/reference/android/service/notification/NotificationListenerService#getActiveNotifications(java.lang.String[])), [SystemClock](https://developer.android.com/reference/android/os/SystemClock#elapsedRealtime()).

## 10. 보존과 스키마 관리

- 앱 전용 DB와 부속 저장 파일을 원문 백업·기기 간 전송 제외 범위로 관리·검증한다.
- 사용자 기록과 규칙이 같은 DB에 있으므로 현재는 전체 DB를 백업 제외한다. 선택 기능인 설정 복원은 별도 허용 데이터만 대상으로 설계한다.
- 비밀번호·Firebase 토큰·개인 도구 설정을 DB·스키마 예시에 넣지 않는다.
- Room 스키마 버전 1부터 내보낸 스키마를 공유해 변경을 검토한다.
- 사용자 기록이 있는 DB에 자동 파괴 재생성 방식의 migration fallback을 사용하지 않는다.
- 스키마 변경은 보존 가능한 migration과 검증 계획을 함께 작성한다.
- 개발 샘플은 전용 메모리 저장소 또는 분리된 debug DB를 사용하고 실사용 집계와 섞지 않는다.

Room의 destructive migration fallback은 경로가 없을 때 데이터를 재생성하며 삭제할 수 있으므로 기록 보존 정책과 맞지 않는다. [Room migration 문서](https://developer.android.com/training/data-storage/room/migrating-db-versions)

## 11. 설계 완료 조건

아래는 구현 이후 확인할 항목이며 실제 DB 테스트 결과가 아니다.

| 확인 ID | 시나리오 | 기대 결과 | 요구사항 연결 |
| --- | --- | --- | --- |
| DB-01 | 부모 설정 초기화·UID A/B | 기존 값 보존, 다른 UID 조회·수정 불가 | AUTH-02~05 |
| DB-02 | 키워드 중복·동시 등록·자기 수정 | UNIQUE와 정규화 일치, 기존 항목 보존 | KEY-02~07 |
| DB-03 | 앱 선택·중요도 동시 변경 | 서로의 테이블을 초기화하지 않고 마지막 선택 해제 시 의사 OFF | APP-01~05, COL-02 |
| DB-04 | 같은 구간 갱신·새 생명주기·같은 내용 | 같은 기록만 UPDATE, 키·내용으로 별개 기록 병합 없음 | COL-05~06 |
| DB-05 | 원문 갱신 중 수동 중요 저장 | 분석 결과만 무효화, user_importance 유지 | ANL-07, ARC-03~05 |
| DB-06 | 같은 버전의 이전 분석 실패가 늦게 완료 | generation 조건으로 새 결과 덮어쓰기 방지 | ANL-08~09 |
| DB-07 | 분석 중 키워드 삭제·앱/점수 설정 변경 | 원래 AnalysisInput의 버전·앱 중요도·설정과 결과 근거 일치, 과거 근거 보존 | KEY-04, ANL-01~06, CFG-04 |
| DB-08 | 개별·전체 삭제와 접수 전후 저장 | 삭제 장벽 이후 이전 INSERT 복원 없음, 새 키는 수집 가능 | COL-09~10 |
| DB-09 | 과거 기록 삭제와 같은 키의 새 활성 기록 | 삭제한 recordId만 대상, 새 기록을 억제하지 않음 | COL-05, COL-10 |
| DB-10 | 중복·지연 제거 | 원래 UID·recordId 최초 제거만 갱신, C/D 중복 없음 | COL-07~08 |
| DB-11 | 그룹 요약·지속·수동 중요 | X에는 남고 A에는 포함, N/I/C/D에서는 제외 | COL-12, STAT-01~06 |
| DB-12 | 판정·반응·처리 방식·앱별 집계 | T/N/A/I와 10종 합·앱별 합 일치, 실패·미관측을 일반으로 대체하지 않음 | STAT-02~07, STAT-12 |
| DB-13 | %, _, ! 포함 검색·빈 검색 | 와일드카드가 아닌 단순 포함, UID·필터 유지 | 명세 3.3 |
| DB-14 | 원문 저장 오류·중지 설정 저장 실패 | 현재 의사 보존, 사용자 중지 후에는 OFF 유지, 오류 구분·재시도 의미 보존 | FLOW-20~22, AC-17 |
| DB-15 | 프로세스 종료 후 RUNNING | 현재 UID만 실패로 정리, 오래된 결과 거부·재시도 가능 | ANL-08~09, ARC-06 |
| DB-16 | 경과 시간 미측정·무효·표본 없음 | C/D 반응 건수 유지, 시간 모름 분류·선택 평균 표본/NULL 일치 | STAT-11, AC-24 |
| DB-17 | migration·백업·샘플 | 기록 보존·원문 외부 복제 제외·실사용 분리 | COL-14, STAT-10 |
| DB-18 | 기존 UID 정상 ON 복원·OFF/BLOCK·직접 인증 | 같은 버전 ALLOW+현재 조건일 때만 새 구간, 보호 기록 없음/불일치·직접 인증은 재개 금지. 화면 없는 기동도 동일 | AC-19, FLOW-24, IFC-01 |
| DB-19 | 기동 준비 대기·오류·중지 저장 실패·중복 | 준비 전 접수 차단. DB OFF 또는 BLOCK 확정 시 다음 기동 재개 금지, 양쪽 미확정 경고. READY 중복·늦은 ALLOW가 현재 상태를 바꾸지 않음 | AC-19, FLOW-25, FLOW-27, IFC-03~04, IFC-19 |
| DB-20 | 삭제 억제 → 실제 제거 → 같은 키 새 게시 | 행 조회 전에 억제 해제, 삭제 행·반응 복원 없이 새 recordId 생성 | AC-20, FLOW-26 |
| DB-21 | 억제 중 내용 변경·시간 경과·과거 구간 제거 | 현재 억제 항목을 해제하지 않고 삭제된 recordId의 지연 작업 무효화 유지 | COL-10, AC-20 |
| DB-22 | 오류 복구 중 새로운 저장 실패 | 이전 블록의 복구 성공으로 새 오류 차단을 해제하지 않음 | FLOW-28, IFC-21 |
| DB-23 | 새 시작 이후 과거 중지 실패 재시도 | 과거 실패 ID는 쓰기 없이 폐기, 최신 의사·control_revision 유지 | FLOW-28, IFC-20 |
| DB-24 | 큐 공간 예약 실패 중 생성·제거·삭제·중지 | 일반 미접수 명령의 연결·억제·DB 효과 없음. 중지는 즉시 OFF·차단, 실패 ID로 재시도 | AC-21, FLOW-29, IFC-23~24 |
| DB-25 | 접수된 작업의 처리 실패·작업자 종료 | 결과/수집 오류 통지, 미완료 티켓 방치·종속 UPSERT·삭제 복원·자동 재전송 없음. 정상 큐는 접수 순서 유지 | AC-21, FLOW-29, IFC-24~25 |
| DB-26 | DB 변경 없는 자정·시각/시간대 변경·복귀 | 새 경계로 DAO 재구성, 같은 읽기 스냅샷과 현재 세대만 공개, 원본 관측 시각 유지 | AC-22, FLOW-30, IFC-26 |
| DB-27 | 세 점수 저장·기본 복원·동일값·UID A/B | 범위/5점 단위·원자 저장, 실제 변경만 rules_revision 증가, 제어/타 규칙 보존 | CFG-01~06, AC-23, IFC-27 |
| DB-28 | 광고 일반 확정·점수 NULL·수동 중요 | AD_LABEL을 정상 완료/NORMAL로 조회, 단일 근거·입력 앱 중요도 보존·가짜 점수 없음·사용자 판정 우선 | ANL-05~06, AC-04, IFC-28 |
| DB-29 | 제목/본문 동일·분류만 변경 | 내용 버전·세대 무효화, 예전 분류 결과 폐기 | COL-06, ANL-07~08, IFC-29 |
| DB-30 | 클릭/삭제의 3분 경계·중복 제거 | 180000ms 포함, 최초 유효 제거만 저장, NULL은 시간 모름 | AC-09, AC-24, IFC-30 |
| DB-31 | 활성·단절·조회 실패·같은 키 다른 구간 | 현재 매핑만 PENDING/LONG_REMAINING, 미확인은 못 봄, 기존 기록 편입/제거 확정 없음 | STAT-06, STAT-13, AC-24, IFC-31 |
| DB-32 | DB 변경 없는 30분 경계·느린 활성 조회 | 같은 기준 시각으로 재분류, 오래된 관측 문맥 폐기·처리 방식 합=N | STAT-06, STAT-12~13, IFC-32 |
| DB-33 | 세 점수 NULL·부분 NULL·기본 복원·중요도 초기화 | 모두 NULL만 미저장, 유효값 동일 시 버전 유지, 부분 NULL은 오류, 중요도 삭제 후 수집 선택 유지 | CFG-01~06, APP-03~05, IFC-33 |
| DB-34 | 과거 인증 문맥의 규칙/점수 요청·동시 쓰기 | 새 요청은 STALE_CONTEXT, 접수된 변경은 원래 UID·순서 유지, 큐 실패와 결과 통지 보장 | AUTH-04~05, AC-21, IFC-34 |

표의 FLOW 식별자는 화면 흐름 설계서, 나머지는 기능 명세서의 요구사항이다.

## 12. 연결 설계 인계

아래는 DB 어댑터와 내부 실행 계층의 연결 계약이다. 공개 Repository·분석기 시그니처와 별도로 구현·검증한다.

| 경계 | 필요한 계약 |
| --- | --- |
| 인증 → 사용자 공간 | 확인된 UID/contextId·초기화·과거 조회/미접수 요청 무효화, 이미 접수한 쓰기는 원래 UID 정책 적용 |
| 리스너 → 쓰기 조정기 | 수집 문맥·recordId·접수 순서·신규/갱신/제거 구분 |
| 수집 제어 → 설정 저장 | 조건부 기동 복원·직접 인증 OFF·재개 보호 기록, 즉시 차단·최신 명령·성공/실패·재시도 |
| ScoringSettingsStore → user_preferences | 세 points 열의 미저장 NULL·범위·원자 저장·실제 변경 시 규칙 버전 증가 |
| AppImportanceStore → app_importance | UID별 중요도 맵·NORMAL 삭제·수집 선택 테이블 독립·규칙 버전 원자 증가 |
| KeywordStore → keyword_rules | StoredKeywords의 정렬/규칙 버전·UNIQUE·편집 대상 없음·변경과 버전 원자성 |
| 저장소 → 분석기 | 분류·세 점수 포함 원자 입력 스냅샷·내용 버전·분석 세대 |
| 분석기 → 저장소 | 원래 AnalysisInput과 output 전달·AD_LABEL 단일 근거 변환·조건부 결과 반영·오래된 결과 폐기 |
| 화면 → 기록·규칙·점수 저장소 | 공개 메서드 유지·현재 contextId 검증·공통 동기 접수·없음/중복/오류 구분 |
| 집계 → 화면 | 고정 DB+현재 관측의 요약·기간·A/I·처리 방식·기준 시각 |

Room 어댑터·공통 쓰기 조정·현재 인증 문맥 검증·AnalysisRunner·활성 조회와 처리 방식 모델 연결은 양승훈 담당이다. 인증·키워드·수동 판정의 공개 계약은 진승재, 분석기·설정 화면·홈/리포트의 공개 계약은 김현우 영역을 사용한다. 처리 방식 모델 확장 시 공통 타입·Repository·호출부·합성 샘플을 함께 맞춘다.

공통 계약은 [연결 인터페이스](./NotificationInsight-interface-design.md)를 따른다.
