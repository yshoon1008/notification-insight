# NotificationInsight DB 설계서

| 항목 | 내용 |
| --- | --- |
| 문서 버전 | 1.0 |
| 작성일 | 2026-11-05 |
| 기준 | [기능 명세서](./NotificationInsight-specification.md) · [화면 흐름 설계서](./NotificationInsight-screen-flow.md) |
| 저장소 | 앱 전용 로컬 Room DB |
| 초기 스키마 버전 | 1 |
| DB 파일명 | notification_insight.db |
| 설계 범위 | 테이블·관계·제약·조회 기준·트랜잭션·메모리 상태 경계 |
| 후속 설계 | 공통 모델·저장소·인증·분석기·화면 연결 인터페이스 |

이 문서는 논리·저장 설계다. SQL은 동작을 설명하는 예시이며 실제 DB·Entity·DAO를 생성하거나 실행한 결과가 아니다.

## 1. 설계 요약

- 영속 테이블은 사용자 설정·앱 설정·키워드·알림 기록의 4개로 구성한다.
- 보관함·반응 분류·통계는 같은 알림 기록에서 조회한다. 원문 복사본·보관 이력·통계 캐시 테이블을 만들지 않는다.
- 모든 데이터의 소유자는 Firebase UID다. Firebase 인증 정보는 본 DB에 저장하지 않는다.
- 수집 구간·활성 알림 연결·현재 구간의 삭제 억제는 메모리에서 관리한다.
- 모든 새 프로세스는 수집 의사 OFF로 시작한다. 저장된 이전 ON으로 자동 재개하지 않는다.
- 신규 기록 생성과 기존 기록 갱신을 구분한다. 분석·반응·수동 판정은 없는 기록을 INSERT하지 않는다.
- 내용 버전과 분석 요청 세대를 함께 검사해 오래된 결과를 거부한다.
- 집계는 같은 읽기 기준으로 수행하고 홈·보관함·통계의 포함 범위를 명시한다.

### 1.1 구조

```mermaid
erDiagram
    user_preferences ||--o{ app_preferences : owns
    user_preferences ||--o{ keyword_rules : owns
    user_preferences ||--o{ notification_records : owns

    user_preferences {
        string owner_uid PK
        boolean collection_requested
        long control_revision
        long rules_revision
    }
    app_preferences {
        string owner_uid PK
        string package_name PK
        boolean collection_enabled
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
        long content_version
        long analysis_generation
        string user_importance
        int removal_reason
    }
```

동일한 UID가 같은 로컬 사용자 공간을 뜻한다. 앱 설정과 알림 사이, 키워드와 과거 분석 근거 사이에는 외래 키를 두지 않는다. 설정 삭제·앱 제거가 과거 기록이나 근거를 지우면 안 되기 때문이다.

## 2. 저장 범위

| 데이터 | 보관 위치 | 복원 기준 |
| --- | --- | --- |
| 수집 시작 의사의 마지막 저장 성공 값 | user_preferences | 같은 UID로 조회하되 새 프로세스에서는 OFF 초기화 |
| 수집 앱·앱 중요도 | app_preferences | 같은 UID·패키지 |
| 키워드 | keyword_rules | 같은 UID |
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
| collection_requested | INTEGER | 불가 | 0, 0/1 | 마지막 저장 성공 값. 새 프로세스에서는 OFF로 초기화 |
| control_revision | INTEGER | 불가 | 0, 0 이상 | 수집 제어 값의 저장 버전 |
| rules_revision | INTEGER | 불가 | 0, 0 이상 | 키워드·앱 중요도 설정 버전 |

- UID가 확인된 뒤 행이 없으면 기본값으로 한 번 생성한다. 기존 설정 전체를 덮어쓰지 않으며 기동 시 수집 의사 OFF 초기화는 8.4절에 따라 해당 값만 갱신한다.
- 조회·초기화 실패를 기본값으로 간주하지 않는다.
- 로그인 여부·이메일·비밀번호·토큰은 저장하지 않는다.
- 부모 설정 행이 존재한다는 사실을 현재 로그인 상태의 증거로 사용하지 않는다. UID는 인증 연결 계층이 확인해 전달한다.
- 규칙 변경은 rules_revision만, 수집 제어 변경은 control_revision과 해당 값만 갱신한다.
- 로그아웃·권한 회수·마지막 앱 해제·사용자 중지는 collection_requested를 0으로 저장한다.
- 단순 화면 이동·일시 연결 단절만으로 이 값을 끄지 않는다.

### 4.2 app_preferences

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| owner_uid | TEXT | 불가 | 복합 PK·FK | 소유 UID |
| package_name | TEXT | 불가 | 복합 PK | 앱 식별자 |
| collection_enabled | INTEGER | 불가 | 0, 0/1 | 수집 대상 선택 |
| importance | TEXT | 불가 | NORMAL | LOW·NORMAL·HIGH |
| app_label_cache | TEXT | 허용 | NULL | 확인한 앱 표시명 캐시 |

PK는 (owner_uid, package_name)이다.

- 행이 정상적으로 없으면 미선택·보통이다. 조회 실패는 미설정이 아니다.
- 중요도만 먼저 저장해도 미선택 상태를 유지한다. 수집 앱 선택만 저장해도 기존 중요도를 보존한다.
- 선택 해제 시 행을 삭제하지 않고 collection_enabled만 0으로 바꾼다.
- 앱 중요도 초기화는 importance만 NORMAL로 바꾼다.
- 앱 이름·표시명 캐시 변화는 분석 규칙 변경으로 세지 않는다.
- 마지막 선택 앱 해제와 collection_requested=0 갱신은 같은 트랜잭션으로 처리한다.
- 현재 노출되지 않는 앱의 설정을 자동 삭제하지 않는다.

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
| first_observed_at | INTEGER | 불가 | 생성 시각 | 최초 관측 |
| last_content_updated_at | INTEGER | 불가 | 생성 시 최초 관측과 같음 | 최근 내용 변경 관측 |
| content_version | INTEGER | 불가 | 1, 1 이상 | 분석 입력 내용 버전 |
| is_group_summary | INTEGER | 불가 | 0, 0/1 | 그룹 요약 여부 |
| is_ongoing | INTEGER | 불가 | 0, 0/1 | 지속 알림 여부 |

PK는 (owner_uid, record_id)다.

- 같은 시스템 키가 다른 구간·생명주기에 재사용될 수 있으므로 키에 UNIQUE를 걸지 않는다.
- 수집 구간을 넘는 자동 병합은 하지 않는다. 같은 내용이라는 이유로 합치지 않는다.
- 제목·본문·자동 분석 대상 여부가 실제로 달라질 때 content_version을 증가시킨다.
- 동일 스냅샷 재전달은 버전·최초 관측 시각·기록 수를 바꾸지 않는다.
- 표시명만 갱신한 경우에는 분석을 무효화하지 않는다.
- is_group_summary와 is_ongoing이 모두 참이어도 제외 기록 한 건으로 센다.

### 4.5 notification_records: 자동 분석과 사용자 판정

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| analysis_status | TEXT | 불가 | WAITING 또는 EXCLUDED | WAITING·RUNNING·COMPLETED·FAILED·EXCLUDED |
| analysis_generation | INTEGER | 불가 | 0, 0 이상 | 분석 시작·무효화의 세대 |
| analysis_content_version | INTEGER | 허용 | NULL | 완료 결과가 분석한 내용 버전 |
| analysis_rules_revision | INTEGER | 허용 | NULL | 사용한 사용자 규칙 버전 |
| analysis_algorithm_version | TEXT | 허용 | NULL | 사용한 점수 규칙 버전 |
| analysis_score | INTEGER | 허용 | 0~100 | 자동 점수 |
| auto_importance | TEXT | 허용 | NULL | IMPORTANT·NORMAL·REVIEW |
| analysis_app_importance | TEXT | 허용 | NULL | 분석에 사용한 앱 중요도 |
| analysis_reason_json | TEXT | 허용 | NULL | 당시 판단 근거 스냅샷 |
| analysis_error_code | TEXT | 허용 | NULL | 제어된 오류 분류 |
| user_importance | TEXT | 허용 | NULL | IMPORTANT·NORMAL, NULL은 지정 없음 |

분석 근거 JSON은 형식 버전, 기본·앱·키워드 기여 점수, 실제 일치 문구·방향, 예외 사유를 포함한다. 전체 원문이나 전체 키워드 목록을 중복 저장하지 않는다. 키워드 ID는 참고값으로만 넣고 FK로 연결하지 않는다.

상태별 저장 불변식:

| 상태 | 자동 결과 | 오류 코드 |
| --- | --- | --- |
| WAITING·RUNNING | 점수·판정·결과 버전·근거 등 완료 결과 필드 NULL | NULL |
| COMPLETED | 현재 버전과 일치하는 결과·근거·사용 설정 채움 | NULL |
| FAILED | 완료 결과 필드 NULL | 제어된 오류 코드 |
| EXCLUDED | 완료 결과 필드 NULL | NULL |

- 사용자 판정은 위 상태와 독립적이다. 자동 결과 갱신 시 이 열을 쓰지 않는다.
- 실패 코드는 설정 조회 실패·분석 실패·실행 중단 등의 분류만 저장한다. 원문·SQL·토큰이 섞인 원시 예외 메시지를 저장하지 않는다.
- 내용 변경 시 완료 결과를 지우고 WAITING 또는 EXCLUDED로 전환한다. 이전 자동 중요 이력은 저장하지 않는다.
- 분석 시작마다 generation을 증가시킨다. 같은 내용 버전의 재시도도 이전 시도와 구분한다.

### 4.6 notification_records: 제거와 선택 시간 지표

| 필드 | 타입 | NULL | 초기값·제약 | 의미 |
| --- | --- | --- | --- | --- |
| removed_observed_at | INTEGER | 허용 | NULL | 최초 유효 제거 관측 시각 |
| removal_reason | INTEGER | 허용 | NULL | OS가 제공한 제거 사유 |
| click_elapsed_ms | INTEGER | 허용 | 0 이상 | 선택 기능의 유효 관측 경과 시간 |

- 제거 시각과 사유는 함께 NULL이거나 함께 채워진다.
- 최초 유효 제거만 반영한다. 이후 중복 이벤트는 덮어쓰지 않는다.
- 반응 상태는 removal_reason에서 계산한다. 중복 상태 열을 저장하지 않는다.
- click_elapsed_ms는 CLICK이며 같은 연속 구간에서 유효하게 측정한 경우에만 채운다.
- 시간 기능 미구현·측정 불가·무효 자료는 NULL이다. 클릭 건수에서는 제외하지 않는다.
- 최초·제거의 날짜 시각을 단순히 빼서 경과 시간을 만들지 않는다.
- 지속적인 활성 여부를 저장한 불리언은 두지 않는다. 제거 미관측은 현재 활성의 증거가 아니다.

## 5. 관계와 인덱스

### 5.1 외래 키

세 자식 테이블의 owner_uid는 user_preferences.owner_uid를 참조한다. ON DELETE RESTRICT, ON UPDATE NO ACTION을 사용하며 UID는 수정하지 않는다.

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
| has_valid_click_elapsed | CLICK이며 유효한 click_elapsed_ms가 존재 |

effective_importance의 사용자 우선순위는 유형 제외보다 먼저 적용한다. 따라서 제외 유형도 수동 중요라면 전체 보관함에 들어간다.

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
| 새 프로세스 수집 초기화 | UID 확인 후 collection_requested=0, 변경 시 control_revision 증가. 규칙·기록 유지 |
| 키워드 등록·수정·삭제·활성 | 해당 변경 + rules_revision 증가 |
| 앱 중요도 변경·초기화 | 해당 열 변경 + rules_revision 증가 |
| 수집 앱 선택 저장 | 선택 변경 + 마지막 앱 해제 시 collection_requested=0·control_revision 증가 |
| 시작·중지 설정 | 최신 명령 확인 + collection_requested·control_revision 갱신 |
| 내용 변경 | 현재 내용 확인 + version 증가 + 자동 결과 삭제 + 분석 상태·generation 무효화 |
| 분석 시작 | 현재 스냅샷 읽기 + RUNNING·generation 갱신 |
| 분석 완료·실패 | 존재·소유·내용 버전·generation 검사 + 해당 결과 열만 갱신 |
| 수동 판정 | 해당 UID·recordId의 user_importance만 갱신 |
| 제거 관측 | 최초 제거 여부 확인 + 사유·관측 시각·선택 시간 동시 저장 |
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

분석 시작 트랜잭션에서 기록 존재·소유자·분석 대상 여부를 확인한 뒤 현재 내용·사용자 rules_revision·앱 중요도·활성 키워드를 함께 읽는다. 제외 유형은 RUNNING으로 바꾸거나 계산 작업을 시작하지 않는다. 정상적인 앱 미설정은 NORMAL, 키워드 0건은 빈 목록이다. 읽기 실패로 트랜잭션이 롤백되면 점수·판정을 만들지 않고 오류를 전달한다.

스냅샷 확보 전 실패는 실제 계산 작업의 실패와 구분한다. DB 쓰기가 가능하면 확인한 UID·기록·내용 버전·세대가 그대로인 경우에만 FAILED로 전환한다. DB 자체를 읽거나 쓸 수 없으면 상태 저장에 성공했다고 가정하지 않고 화면에 저장소 오류·재시도를 제공한다.

분석 세대를 증가시켜 RUNNING으로 만든 뒤 스냅샷을 반환한다. 설정이 나중에 바뀌어도 이 작업은 고정한 값으로 계산한다.

완료 반영의 핵심 조건은 다음과 같다. 실제 열 목록은 구현에서 확정한다.

```sql
UPDATE notification_records
SET analysis_status = 'COMPLETED',
    analysis_content_version = :expectedContentVersion,
    analysis_rules_revision = :rulesRevision,
    analysis_algorithm_version = :algorithmVersion,
    analysis_score = :score,
    auto_importance = :importance,
    analysis_app_importance = :appImportance,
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
| 기동 초기화 완료 | 새 프로세스의 OFF 초기화 저장 성공 여부. 완료 전 시작·자동 수집 차단 |
| 저장 오류 차단 | 원문 저장·수집 큐 실패 후 자동 재개 방지 |
| 제어 설정 저장 오류 | 시작 실패·중지 저장 실패의 안내와 재시도 구분 |
| 선택 경과 시간 시작값 | 같은 구간의 단조 증가 시계 값 |

연결 단절·구간 종료 후 활성 키·억제 상태를 DB에서 복원하지 않는다. 이미 접수한 쓰기의 취소·삭제 보호는 해당 작업이 끝날 때까지 유지하며 구간 종료를 이유로 안전 검사를 먼저 해제하지 않는다.

### 8.2 사용자 중지와 저장 오류

DB의 collection_requested는 **마지막 저장 성공 값**이다. 현재 실행의 즉시 중지 여부를 DB 재조회 결과 하나로 되돌리지 않는다.

- 중지는 먼저 접수를 차단하고 현재 의사를 OFF로 바꾼다. 그다음 OFF 저장을 요청한다.
- 중지 저장 실패 시 현재 실행은 계속 중지한다. 재시도는 OFF 저장만 수행한다.
- 중지 뒤 늦은 원문 저장 실패는 보조 오류로 남기고 주 상태를 오류에 의한 수집 시도 상태로 바꾸지 않는다.
- 원문 저장 오류 당시 의사가 ON이면 오류 차단 상태다. 재시도 성공·최신 의사·수집 조건을 모두 확인해야 재개한다.
- 연결 복귀·탭 이동·과거 시작 요청 완료로 오류 차단을 자동 해제하지 않는다.
- control_revision과 런타임 요청 순서를 함께 사용한다. DB 버전만으로 아직 저장되지 않은 최신 중지를 알아낼 수는 없다.
- 저장 오류 차단에는 실행 중 blockId를 부여한다. 복구 접수·완료의 블록이 모두 같을 때만 해제하며, 중간의 새 오류는 새 블록으로 유지한다.
- 중지 저장 재시도는 원래 실패 요청 ID와 현재 OFF 의사를 확인한다. 새 시작·다른 중지로 대체된 실패의 재시도는 DB·현재 제어 상태를 바꾸지 않는다.

DB가 OFF를 저장하지 못하면 이전 성공 값 ON이 남을 수 있다. 이 값을 다음 프로세스의 수집 허가로 사용하지 않는다. 모든 새 프로세스의 현재 의사는 OFF이며 8.4절의 초기화와 사용자 시작을 거쳐야 한다. 따라서 중지 저장 실패 뒤 프로세스가 종료돼도 자동 재개는 금지된다. 저장 실패 사실을 별도로 영속 기록할 필요는 없다.

### 8.3 제어값 저장

시작은 큐 공간 예약에 성공한 접수 지점에서 최신 제어 요청을 갱신한다. 유효한 중지는 저장 접수 성공 여부와 무관하게 즉시 최신 제어 요청·OFF·차단을 적용한다. 오래된 시작 명령은 저장 전 최신 여부를 확인해 생략하고, 완료 후에도 현재 의사·화면을 바꾸지 않는다. 이미 실행 중인 과거 ON 저장이 먼저 커밋돼도 현재 의사를 다시 켜지 않으며 뒤따르는 최신 OFF 저장은 기존 순서대로 처리한다.

DB 갱신은 읽은 control_revision에 대한 조건부 UPDATE와 증가를 사용한다. 충돌 시 최신 명령만 재조회·재시도한다. 키워드·앱 중요도 저장이 오래된 user_preferences 전체 행으로 수집 의사를 덮어쓰지 않게 한다.

같은 프로세스의 화면 복귀·일시 재연결은 현재 의사·권한·연결·선택 앱·저장 오류를 재확인한다. 새 프로세스·직접 로그인·UID 전환·로그아웃 후 재로그인은 사용자의 시작을 기다린다.

### 8.4 새 프로세스의 수집 초기화

- 모든 새 프로세스는 인증 확인·리스너 연결보다 먼저 현재 수집 의사를 OFF로 두고 게시·갱신·제거 이벤트 접수를 차단한다. DB의 이전 값이 ON이어도 적용하지 않는다.
- UID 확인 후 해당 UID의 저장된 수집 의사를 OFF로 초기화한다. 기존 앱 선택·키워드·알림 기록·판정은 유지한다.
- OFF 초기화가 대기 중이거나 실패하면 시작 요청을 허용하지 않는다. 실패 시 OFF 초기화만 재시도하며, 성공 자체로 수집하지 않는다.
- 초기화 완료 뒤 사용자의 명시적 시작, ON 저장 성공, 최신 요청·수집 조건 재확인을 모두 거쳐야 수집한다. 리스너 연결·인증 복원·화면 복원은 시작 요청이 아니다.
- 이 정책은 이전 중지 저장의 성공·실패와 관계없이 모든 새 프로세스에 적용한다. 실패 사실의 별도 영속 기록은 요구하지 않는다.
- 같은 프로세스·같은 인증 문맥의 화면 재생성·백그라운드 복귀·일시 재연결은 OFF 초기화를 반복하지 않는다. 현재 의사가 ON이고 오류 차단이 없으며 수집 조건을 만족할 때만 새 구간으로 재연결할 수 있다.
- 같은 문맥에서 초기화가 이미 완료됐다면 중복 요청은 현재 상태만 반환하고 OFF를 다시 저장하지 않는다. 진행 중 중복은 BUSY로 거부하며 실패한 초기화만 재시도한다.

명시적 로그인·가입·UID 전환·로그아웃 후 재로그인도 새 인증 문맥을 OFF로 준비한다. 같은 UID의 토큰 갱신·화면 재구독은 새 인증 문맥으로 취급하지 않는다. 프로세스 재시작은 로그아웃·기록 삭제를 뜻하지 않는다.

DB의 OFF 초기화는 사용자 부모 행 준비와 collection_requested=0 갱신을 같은 트랜잭션으로 처리한다. 기존 값이 ON일 때만 control_revision을 증가시키고 이미 OFF이면 불필요한 버전 증가는 하지 않는다. 커밋과 현재 contextId를 확인한 뒤에만 준비 완료로 공개한다.

기동 초기화 완료·blockId·실패 요청 ID는 현재 실행의 상태다. 새 영속 테이블은 추가하지 않으며 과거 ON을 현재 의사로 다시 적용하지 않는다.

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

비율은 실수로 계산해 정수 나눗셈의 절삭을 피한다. 예를 들어 100.0 × C ÷ N을 사용하며 N=0은 계산 전에 분기한다. 분포의 N=0은 0%와 대상 없음, 관측 클릭 비중의 N=0은 관측 없음으로 표시한다.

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

### 9.3 선택 시간 지표

C 중 click_elapsed_ms가 유효한 K건만 평균을 계산한다. NULL은 0초로 바꾸지 않는다. 평균·K·C−K를 제공하고 K=0이면 관측 없음이다.

경과 시간은 현재 구간의 메모리 시작값으로 계산한 최종 duration만 저장한다. 프로세스 재시작 이후 단조 증가 시계의 시작점을 복원하는 열·테이블은 만들지 않는다.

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
| DB-03 | 앱 선택·중요도 동시 변경 | 서로의 열을 초기화하지 않고 마지막 해제 시 의사 OFF | APP-01~05, COL-02 |
| DB-04 | 같은 구간 갱신·새 생명주기·같은 내용 | 같은 기록만 UPDATE, 키·내용으로 별개 기록 병합 없음 | COL-05~06 |
| DB-05 | 원문 갱신 중 수동 중요 저장 | 분석 결과만 무효화, user_importance 유지 | ANL-07, ARC-03~05 |
| DB-06 | 같은 버전의 이전 분석 실패가 늦게 완료 | generation 조건으로 새 결과 덮어쓰기 방지 | ANL-08~09 |
| DB-07 | 분석 중 키워드 삭제·앱 설정 변경 | 시작 스냅샷과 결과 근거 일치, 과거 근거 보존 | KEY-04, ANL-01~06 |
| DB-08 | 개별·전체 삭제와 접수 전후 저장 | 삭제 장벽 이후 이전 INSERT 복원 없음, 새 키는 수집 가능 | COL-09~10 |
| DB-09 | 과거 기록 삭제와 같은 키의 새 활성 기록 | 삭제한 recordId만 대상, 새 기록을 억제하지 않음 | COL-05, COL-10 |
| DB-10 | 중복·지연 제거 | 원래 UID·recordId 최초 제거만 갱신, C/D 중복 없음 | COL-07~08 |
| DB-11 | 그룹 요약·지속·수동 중요 | X에는 남고 A에는 포함, N/I/C/D에서는 제외 | COL-12, STAT-01~06 |
| DB-12 | 상태·판정·반응·앱별 집계 | 세 불변식·목록 건수 일치, 미관측·실패를 일반으로 대체하지 않음 | STAT-02~07 |
| DB-13 | %, _, ! 포함 검색·빈 검색 | 와일드카드가 아닌 단순 포함, UID·필터 유지 | 명세 3.3 |
| DB-14 | 원문 저장 오류·중지 설정 저장 실패 | 현재 의사 보존, 사용자 중지 후에는 OFF 유지, 오류 구분·재시도 의미 보존 | FLOW-20~22, AC-17 |
| DB-15 | 프로세스 종료 후 RUNNING | 현재 UID만 실패로 정리, 오래된 결과 거부·재시도 가능 | ANL-08~09, ARC-06 |
| DB-16 | 선택 경과 시간 미측정·무효·표본 없음 | C는 유지, K와 제외 수·관측 없음 일치 | STAT-11 |
| DB-17 | migration·백업·샘플 | 기록 보존·원문 외부 복제 제외·실사용 분리 | COL-14, STAT-10 |
| DB-18 | 정상 수집 또는 중지 저장 실패·이전 ON·새 프로세스 | 메모리 OFF, DB OFF 초기화 후에도 사용자 시작 필요. 리스너 연결만으로 재개 없음 | AC-19, FLOW-24, IFC-01 |
| DB-19 | 기동 OFF 초기화 대기·실패·재시도·중복 | 준비 전 수집 차단, 성공만으로 ON 전환 없음. READY 중복은 OFF 재저장 없음, 규칙·기록 보존 | AC-19, FLOW-25, FLOW-27, IFC-04, IFC-19 |
| DB-20 | 삭제 억제 → 실제 제거 → 같은 키 새 게시 | 행 조회 전에 억제 해제, 삭제 행·반응 복원 없이 새 recordId 생성 | AC-20, FLOW-26 |
| DB-21 | 억제 중 내용 변경·시간 경과·과거 구간 제거 | 현재 억제 항목을 해제하지 않고 삭제된 recordId의 지연 작업 무효화 유지 | COL-10, AC-20 |
| DB-22 | 오류 복구 중 새로운 저장 실패 | 이전 블록의 복구 성공으로 새 오류 차단을 해제하지 않음 | FLOW-28, IFC-21 |
| DB-23 | 새 시작 이후 과거 중지 실패 재시도 | 과거 실패 ID는 쓰기 없이 폐기, 최신 의사·control_revision 유지 | FLOW-28, IFC-20 |
| DB-24 | 큐 공간 예약 실패 중 생성·제거·삭제·중지 | 일반 미접수 명령의 연결·억제·DB 효과 없음. 중지는 즉시 OFF·차단, 실패 ID로 재시도 | AC-21, FLOW-29, IFC-23~24 |
| DB-25 | 접수된 작업의 처리 실패·작업자 종료 | 결과/수집 오류 통지, 미완료 티켓 방치·종속 UPSERT·삭제 복원·자동 재전송 없음. 정상 큐는 접수 순서 유지 | AC-21, FLOW-29, IFC-24~25 |
| DB-26 | DB 변경 없는 자정·시각/시간대 변경·복귀 | 새 경계로 DAO 재구성, 같은 읽기 스냅샷과 현재 세대만 공개, 원본 관측 시각 유지 | AC-22, FLOW-30, IFC-26 |

표의 FLOW 식별자는 화면 흐름 설계서, 나머지는 기능 명세서의 요구사항이다.

## 12. 연결 설계 인계

아래 경계는 연결 인터페이스 문서에서 선언하며 실제 구현 범위는 구현·검증 상태에서 확인한다.

| 경계 | 필요한 계약 |
| --- | --- |
| 인증 → 사용자 공간 | 확인된 UID 전달·초기화·계정 전환 작업 취소 |
| 리스너 → 쓰기 조정기 | 수집 문맥·recordId·접수 순서·신규/갱신/제거 구분 |
| 수집 제어 → 설정 저장 | 새 프로세스 OFF 초기화·수동 시작, 즉시 차단·최신 명령·성공/실패·재시도 |
| 저장소 → 분석기 | 원자적인 입력 스냅샷·내용 버전·분석 세대 |
| 분석기 → 저장소 | 조건부 결과 반영·오래된 결과 폐기 |
| 화면 → 기록·규칙 저장소 | UID별 명시 동작·없음/중복/오류 구분 |
| 집계 → 화면 | 일관된 요약 묶음·기간·유형·A/I 범위 |

주 담당은 양승훈이며, 인증·키워드·수동 판정은 진승재, 분석 스냅샷·결과·집계는 김현우와 함께 확인한다.

공통 계약은 [연결 인터페이스](./NotificationInsight-interface-design.md)를 따른다.
