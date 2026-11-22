# T-04 구현 후 검증 절차

아래는 각 구현 단위 이후 실행할 절차와 기대 결과다. 결과 기록은 공유 문서의 완료 체크로 남기지 않고 Git에서 제외되는 `.local`에 보관한다.

## 준비

- [README 개발 환경](../../README.md#개발-환경)에 맞춰 SDK 37·Gradle JDK 25를 준비한다. 기존 빌드 스택은 변경하지 않는다.
- DB 검증은 AndroidJUnitRunner·합성 UID/자료를 사용하는 테스트다. Firebase·알림 접근 권한·실제 알림 원문은 필요하지 않다.
- instrumentation 단계에서는 Android Studio에서 가상기기 또는 연결한 테스트 기기를 준비하고, 아래 Gradle 명령으로 검증을 실행한다.
- 테스트마다 새 in-memory DB를 만들고 종료 시 닫는다. 제품 DB와 파일을 공유하지 않는다. 파일 보존 검증도 테스트 전용 이름을 사용한다.

## 빌드·코드 생성

Windows에서는 저장소 루트에서 다음 순서로 실행한다. macOS/Linux에서는 `./gradlew`에 같은 task를 전달한다.

M1 설정 후에는 플러그인·의존성 해석과 기존 앱 빌드를 먼저 확인한다.

```powershell
.\gradlew.bat :app:assembleDebug
```

M3에서 실제 Database·Entity·View를 등록한 뒤 코드 생성과 컴파일을 확인한다.

```powershell
.\gradlew.bat :app:kspDebugKotlin :app:compileDebugKotlin
```

기대 결과는 DB 구현체 생성, View SQL/DAO 컴파일, `app/schemas` 아래 version 1 JSON 출력이다. 생성 JSON에서 5개 영속 테이블·View·열·복합 PK·FK·unique·인덱스·NULL·SQL 기본값을 기준 설계와 대조한다. 특히 별도 app_importance, nullable points 세 열, notification_category·analysis_decision_rule·removal_elapsed_ms를 확인한다. Room 내부 메타데이터 테이블은 제품 테이블 수에 포함하지 않는다. Entity가 없는 M1만으로 생성 구현체와 스키마 완성을 판정하지 않는다.

생성 파일은 [app/schemas/com.team8.notificationinsight.data.local.NotificationInsightDatabase/1.json](../../app/schemas/com.team8.notificationinsight.data.local.NotificationInsightDatabase/1.json)이다. 테스트 APK의 schema asset 경로는 `com.team8.notificationinsight.data.local.NotificationInsightDatabase/1.json`이며 테스트 Context의 AssetManager에서 읽는다. 생성 JSON을 직접 편집하거나 실제 .db 파일을 공유하지 않는다.

테스트 실행을 보류하고 컴파일·APK 구성만 확인할 때는 다음 명령을 사용한다. 이 명령은 테스트 메서드를 실행하지 않는다.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest
```

M4/M5의 최종 검증은 아래 순서로 실행한다. 컴파일 통과와 실제 테스트 통과를 구분한다.

```powershell
.\gradlew.bat :app:testDebugUnitTest
.\gradlew.bat :app:assembleDebugAndroidTest
.\gradlew.bat :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.package=com.team8.notificationinsight.data.local
.\gradlew.bat :app:assembleRelease
.\gradlew.bat :app:lintDebug
```

instrumentation이 schema assets를 참조할 수 있게 `app/schemas`를 테스트 assets로 연결한다. 의존성/코드 생성 오류가 나면 해당 원인을 먼저 해결하고 기존 AGP·Gradle·JDK를 자동 업그레이드하지 않는다.

내부 호출 타입과 반환값은 [저장 계약의 스냅샷·시그니처](./contracts/persistence.md#preferencesdao-연산)를 따른다. 새 부모 준비와 OFF 초기화는 해당 DAO 연산을 명시적으로 호출하는 검증이며 파일을 여는 검증과 분리한다.

테스트 전용 파일 이름은 `notification_insight_test_<고유값>.db`로 생성한다. 파일 소유자는 동시 작업 종료를 기다린 뒤 close하며 빌린 fixture는 파일 DB를 닫지 않는다. 재개방 비교 후 전용 파일과 부속 파일을 앱 Context의 deleteDatabase로 정리한다. 제품 DatabaseFactory.get이나 실제 사용자 파일을 테스트 정리에 사용하지 않는다.

## 기대 결과

| 확인 | 합성 시나리오 | 기대 결과·범위 |
| --- | --- | --- |
| UID·부모 | UID A/B 준비, 같은 내부 ID의 각 UID 행 조회, 부모 없는 자식 INSERT, 자식 있는 부모 DELETE | 조회 분리, orphan 거부, RESTRICT 적용. DB-01의 저장 계층 |
| 키·중복 | 같은 UID의 normalized_phrase 중복, 다른 UID의 같은 문구, 동일 시스템 키의 다른 recordId | 같은 UID 문구만 UNIQUE 거절. 시스템 키로 기록 병합하지 않음. DB-02의 제약 부분 |
| 기본 생성 | 설정·규칙·기록이 있는 UID를 다시 준비 | 기존 값·revision 보존, REPLACE 없음 |
| DB 객체 공유 | 테스트 전용 소유자에서 반복·동시 획득, 서로 다른 DAO 사용 | 같은 인스턴스 공유, 생성 중복 없음. 해당 소유자가 사용 종료 후 close하며 제품 공유 인스턴스와 분리 |
| 독립 설정 | 중요도 HIGH 저장 후 선택/해제, 선택한 앱의 중요도 NORMAL 초기화 | 별도 테이블의 값을 보존. NORMAL은 중요도 행만 삭제하고 선택 유지. 마지막 선택 해제 시 수집 요청 OFF 동시 저장. DB-03/33 |
| 점수 미저장·기본 복원 | 부모의 세 점수 모두 NULL, 부분 NULL fixture, 40/20/5 저장, 변경 후 기본 복원 | 모두 NULL만 정상 미저장. 부분 NULL은 오류. NULL→명시적 DEFAULT는 유효값 동일로 버전 유지, 실제 변경/복원만 한 번 증가. DB-27/33 |
| 점수 범위 | keyword/app 0·50과 category 0·20, 범위 밖 값·5의 배수가 아닌 값 | 유효값 저장, 범위/단위 위반은 변경 없음. 읽기 손상을 기본값으로 대체하지 않음 |
| 버전·충돌 | 같은 기대 제어 버전으로 다른 요청 2개, 동일값 재저장, 중요도/점수만 변경 | 오래된 제어 쓰기는 충돌·효과 없음. 실제 변경만 해당 revision 증가. 규칙/제어 버전 분리 |
| 원자 실패 | 선택/OFF, 중요도/규칙 버전, 세 점수/규칙 버전 사이에 의도적 DB 실패 유발 | 한쪽만 저장된 상태 없음. 테스트 전용 실패 장치 사용, 제품 예외 메시지에 SQL/입력 노출 없음 |
| OFF 초기화 | 기존 ON·선택·키워드·기록을 두고 initializeCollectionOff 실행, 이후 반복 | ON→OFF에서만 제어 버전 증가, 나머지 데이터 보존. 이미 OFF이면 버전 유지. DB-18/19의 저장 부분 |
| 열기·조회 | 파일 DB를 닫고 다시 열기, readSnapshot·단건 View 조회 | 설정 임의 변경·레코드 삭제·수집 시작 없음. 파일 재개방은 OFF 초기화 호출과 구분 |
| 판정 View | 완료/대기/실패·과거 내용 버전, 수동 IMPORTANT/NORMAL, 제외 유형의 수동 IMPORTANT | 수동 우선. 유효하지 않은 자동 결과는 미판정. 제외 유형 수동 중요는 A 기준에 포함. DB-11/12의 계산 부분 |
| 필수 결과·경계값 | 유효 SCORED fixture의 필수 결과를 하나씩 NULL·허용 범위 밖·빈 문자열로 변경. 점수 -1/0/100/101 비교 | [유효 판정 조건표](./data-model.md#유효-자동-판정-조건)에 따라 flag 0/1. SCORED의 점수 NULL·-1·101은 무효, 0·100은 범위 내. 수동 판정 없는 무효 자동 결과는 최종 NULL |
| 광고 SQL 조건 | AD_LABEL의 점수 NULL·NORMAL·유효 입력 앱 중요도 fixture와 점수 0·자동 IMPORTANT·앱 중요도 NULL·알 수 없는 내부 방식 비교 | 정상 광고는 flag 1·최종 NORMAL. 나머지는 flag 0. 수동 중요는 우선하며 광고 근거 JSON 의미 검증은 T-12. DB-28 |
| 스냅샷 보존 | 현재 rules_revision과 다른 완료 결과, 서로 다른 유효 analysis_algorithm_version을 가진 완료 fixture | 과거 스냅샷이라는 이유로 자동 결과 무효화 없음. 점수에서 판정을 다시 계산하지 않음 |
| 반응 View | 미관측, CLICK, CANCEL/CANCEL_ALL, 그 밖의 사유에 removal_elapsed_ms 없음/0/유효값 fixture | UNOBSERVED/CLICK/DISMISSED/OTHER 구분. 사유와 관계없이 유효 제거 시간 flag 적용. 시간 모름 C/D/O도 반응 유지, 미측정은 0으로 대체하지 않음. DB-16의 계산 부분 |
| 분류 보존 | notification_category 미제공·알려진 값·알 수 없는 문자열 fixture | 원값/NULL 보존. 분류만 바뀔 때 버전 증가·결과 무효화는 T-08/T-12의 후속 검증 |
| 변환 오류 | 알려지지 않은 enum 식별자를 테스트 fixture로 주입 후 조회 | 읽기 오류로 구분하며 일반/보통으로 대체하지 않음 |

파일 공유·종료·재개방은 DatabaseSchemaTest, 동시 요청·중간 실패·버전 한계는 PreferencesDaoTest, 원문 분류 보존·enum 오류·SQL/JSON 경계는 NotificationProjectionTest에서 확인한다. 동시 요청은 동기화 신호로 함께 출발시키며 임의 대기 시간에 성공 여부를 의존하지 않는다. 실패 유도 트리거는 격리된 테스트 DB에만 만들고 제품 DAO에 테스트 분기를 추가하지 않는다.

비어 있지 않은 잘못된 JSON이 View의 SQL 존재 조건을 만족하는 시나리오는 codec 검증이 필요함을 드러내는 검증이다. 이 경우 SQL flag가 1이라는 이유로 제품의 정상 분석 결과·집계를 공개하지 않는다. T-12/T-19의 저장/읽기 codec 연결은 별도로 확인한다.

스키마 검증과 fixture는 [데이터 모델](./data-model.md), 설정 기대값은 [내부 저장 계약](./contracts/persistence.md)을 따른다. SQL 계산값의 검증과 알려지지 않은 enum의 디코딩 오류는 구분한다. 잘못된 점수·상태·JSON이 전부 SQL CHECK로 차단된다고 기대하지 않는다. T-04에서 근거 문자열이 존재한다는 사실만으로 JSON 구조 검증을 통과했다고 판정하지 않는다. 키워드 정규화·알림 쓰기·분석 결과 검증은 각 후속 저장 경계에서 별도로 확인한다.

## 후속 작업에 남는 검증

- DB-18/19의 실제 조건부 기동 복원·직접 인증 OFF·재개 보호·READY 중복·준비 실패 중 접수 차단: T-06/T-07.
- 알림 신규/갱신/제거/삭제·최신 요청·큐 포화·삭제 억제·낡은 분석 결과: T-08/T-09/T-12.
- UID 전환·로그아웃 시 수집·조회 문맥 종료와 같은 공유 DB 유지: T-06/T-07 연결 시 확인. T-04의 파일 재개방·소유자 검증을 인증 통합 검증으로 대신하지 않는다.
- 세 Store의 실제 관측·읽기 실패 Flow·대상 없음 false·커밋/예외 반환과 기존 공개 저장소 주입: 양승훈의 후속 통합. KeywordStore의 키워드/규칙 버전 원자 읽기와 변경/버전 원자 쓰기도 여기서 확인한다.
- 현재 contextId 검증·공통 동기 접수·규칙/점수 쓰기와 큐 실패: DB-34·IFC-34의 실제 저장소 연결에서 확인. DAO의 UID 검사나 개별 Mutex로 대신하지 않는다.
- JSON 구문·형식 버전·필수 항목을 저장/읽기에서 검증하고 손상 시 목록·상세·집계가 데이터 오류를 일관되게 공개하는 경로: T-12/T-19. 실제 자동 결과의 제품 연결 선행 조건으로 확인.
- 원래 AnalysisInput을 넘기는 결과 저장·분류 단독 변경 시 이전 결과 폐기: T-08/T-12, DB-07/29.
- 실제 제거 시간 단조 측정·3분 경계·현재 활성 확인·처리 방식 10종·실시간 집계·날짜/시간대/30분 경계 재조회: T-05/T-09/T-19, DB-30~32. T-04 fixture 검증은 실제 측정을 대신하지 않는다.
- 실제 DB/WAL/SHM의 백업·기기 이전 제외와 migration 데이터 보존: T-21 및 다음 스키마 버전.
- 인증→선택→사용자 시작→실제 알림 저장의 전체 연결: T-22.

T-04의 파일 재개방·in-memory 검증을 실제 수집·백업·인증 통합 검증으로 확대해 해석하지 않는다. 로그와 공유 자료에는 개인 원문·토큰·실제 DB 파일을 넣지 않는다.
