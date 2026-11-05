# Tasks: T-05 첫 단위 — 권한·연결 확인

**입력**: [기존 명세 연결](./spec.md), [재사용·구현 계획](./plan.md)
**범위**: US1 한 단위. 작업 정의·의존성·완료 기준만 다루며 개인 진행 상태는 포함하지 않는다.
**담당**: 양승훈. 이 목록으로 T-05 전체 완료를 선언하지 않는다.

## Format

T001 형태는 이 기능 안의 작업 ID다. 상위 계획의 T-05와 구분한다.
[P]는 선행 작업 없이 서로 다른 파일에서 진행할 수 있는 작업이다.

## Phase 1: Setup

T-01·T-02의 공통 모듈·모델·포트·테마를 재생성하지 않고 필요한 경계만 확장한다.
기존 명세·지원 스크립트는 유지하며 브랜치 전환·커밋은 이 문서 작성에 포함하지 않는다.

## Phase 2: Foundational

- T001 [P] 기존 NotificationAccessPort를 구현하는 app/src/debug/java/com/team8/notificationinsight/probe/AndroidNotificationAccessPort.kt를 작성한다. 정확한 서비스 컴포넌트 확인, API 26/27 이상 분기, NEW_TASK·두 단계 설정 fallback을 적용한다. app/src/main/java/com/team8/notificationinsight/core/model/Results.kt에 SETTINGS_UNAVAILABLE만 추가하고 docs/NotificationInsight-interface-design.md의 오류 예시도 맞춘다.
- T002 [P] app/src/debug/java/com/team8/notificationinsight/probe/ProbeConnectionState.kt와 ProbeNotificationListener.kt에 연결 사실만 제공한다. 제약은 “초기값 false · 프로세스 메모리 전용”이다. 연결/단절/종료 콜백만 갱신하며 “화면 재생성으로 초기화하지 않음”을 지킨다. 게시·제거 payload는 읽거나 접수하지 않는다.

## Phase 3: User Story 1 — 권한과 연결 확인 (P1)

**목표**: debug 앱에서 설정을 열고 돌아와 승인·실제 연결 여부를 각각 확인한다.
**독립 검증**: 미허용·연결 대기·연결됨·조회 실패를 구별하고 모든 경우 수집 OFF를 유지한다.

### 경계 검증

- T003 [US1] app/src/testDebug/java/com/team8/notificationinsight/probe/NotificationAccessProbeTest.kt에 가짜 포트·연결 상태로 확인할 사례를 작성한다. 조회 실패와 false, 설정 두 단계 실패, 권한 허용만으로 연결되지 않음, 화면 재생성 중 연결 보존, 새 프로세스 초기 false를 검증한다. 실제 OS 연결 여부는 이 테스트 통과로 판단하지 않는다.

### 구현과 연결

- T004 [US1] app/src/debug/AndroidManifest.xml과 app/src/debug/res/values/strings.xml에 검증 리스너만 등록한다. BIND_NOTIFICATION_LISTENER_SERVICE·exported=false·대상 ComponentName 일치를 확인하고 main/release manifest에는 등록하지 않는다.
- T005 [US1] app/src/debug/java/com/team8/notificationinsight/probe/NotificationAccessProbeViewModel.kt와 NotificationAccessProbeScreen.kt를 작성한다. access는 `LoadState<AccessSnapshot>`, 설정 오류는 “AppError 또는 null. 원시 예외·원문 없음”으로 유지한다. 진입/전경 복귀마다 권한을 재조회하고 실제 연결은 프로세스 상태를 구독한다. 연결됨과 수집 OFF를 구별한다.
- T006 [US1] app/src/debug/java/com/team8/notificationinsight/app/AppEntry.kt에 검증 화면 열기·샘플 복귀를 추가한다. 기존 AppShell·공통 AppContainer·가짜 인증/저장소는 변경하지 않고 UserContext·CapturePermit 생성·실제 이벤트 제출 없이 연결한다.

## Final Phase: Validation & Handoff

- T007 허용된 구현 검증에서 debug/release 빌드·단위 검증·Lint·merged manifest/APK 분리를 확인하고, specs/001-notification-access-probe/quickstart.md의 기기별 시나리오 결과를 Git에서 제외되는 로컬 기록에 남긴다. 기기가 없거나 관측하지 못한 항목은 미실행/미관측으로 남기며 원문·시스템 키는 기록하지 않는다.

## Dependencies

- T001과 T002는 서로 독립이며 병행 가능한 유일한 작업 쌍이다.
- US1 진입 전 T001·T002를 완료한다.
- T003은 검증 기준을 고정하며 T005의 상태/오류 동작과 함께 통과시킨다.
- T004·T005 뒤 T006으로 진입점을 연결하고, T003~T006 완료 뒤 T007을 수행한다.

## Implementation Strategy

첫 구현 단위는 US1이다. 실제 수정 범위는 T001~T006, 완료 확인은 T007이다.
개별 작업 ID를 지정해 요청하면 그 작업과 필요한 선행 범위만 다루고 나머지는 자동 진행하지 않는다.
개인 완료 체크·앱 변경·테스트·실행 결과는 로컬 작업 기록에 남긴다. 공유 작업 정의에 개인 진행 상태를 덧붙이지 않는다.

## 후속 T-05 범위

앱 목록·선택, 실제 게시/갱신/제거 관측, 시계·날짜 변경 신호는 상위 T-05의 남은 부분이다.
원문 수집은 기존 인증·수집 제어·저장 경계가 준비된 뒤 별도 작업으로 연결한다.
