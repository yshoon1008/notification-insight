# Implementation Plan: T-05 권한·연결 확인

**Date**: 2026-11-05 | **Spec**: [기존 명세 연결](./spec.md)
**Spec Kit 기능 식별자**: 001-notification-access-probe

## Summary

기존 검증 앱의 권한·연결 처리 패턴을 현재 공통 계약에 맞춰 선별 적용한다.
첫 구현 단위는 US1의 debug 전용 권한·연결 확인 경로다. 알림 이벤트·원문·영구 저장은 접수하지 않는다.
이 문서는 구현 범위·구조·검증 기준을 정의한다. 개인 실행 결과와 진행 상태는 포함하지 않는다.

## Technical Context

| 항목 | 적용 |
| --- | --- |
| 언어·의존성 | 기존 Kotlin·Compose·Lifecycle·Core KTX·coroutines 설정 유지. 신규 라이브러리 없음 |
| 플랫폼 | minSdk 26, compileSdk/targetSdk 37 |
| 저장 | 연결 상태는 프로세스 메모리만 사용. Room·설정 파일 추가 없음 |
| 검증 | 기존 JUnit 4 기반 상태/오류 검증, 구현 후 OS 연결 확인 및 manifest/APK 분리 확인 |
| 실행 특성 | 콜백은 연결 사실만 갱신. 원문 읽기·I/O·활성 알림 조회·상시 폴링 없음 |
| 범위 | 단일 app 모듈의 debug 기능 1개. release 진입·기존 샘플·공통 Repository 유지 |

기술 판단은 [research](./research.md), 상태와 계약은 [data-model](./data-model.md) 및
[contracts](./contracts/access-probe.md)를 따른다. 실제 기기 동작은 구현 후 검증 대상으로 삼는다.

## Constitution Check

| 기준 | 적용 기준 |
| --- | --- |
| 한 기능·한 단계 | 권한·연결의 한 단위 US1만 구현. 상위 T-05의 나머지 기능은 후속 범위 |
| 기존 명세 사용 | spec.md는 기존 ID·문서의 참조 진입점 |
| 기존 코드 보존 | 현재 AppShell·공통 모델·샘플을 일괄 이식·재작성하지 않음 |
| 계정·원문 경계 | UID 생성·알림 payload 읽기·저장·수집 시작 없음 |
| 증거 구분 | 계획·이전 검증 결과·미실행 기기 확인을 구분 |

공식 스킬·템플릿·지원 스크립트는 수정하지 않는다.

## 기존 코드의 재사용 판단

| 기존 파일·처리 | 판단 | 새 프로젝트에 적용할 부분 |
| --- | --- | --- |
| InsightNotificationListener의 연결·단절·종료 콜백 | 패턴 참고 | debug 연결 상태만 갱신. 기존 Application/저장소 캐스팅 제거 |
| MainActivity의 onResume 권한 확인 | 수정 적용 | 검증 화면 진입·전경 복귀 시 포트 재조회. 복원된 과거 권한 값에 의존하지 않음 |
| MainActivity의 설정 열기·fallback | 수정 적용 | applicationContext에 맞는 NEW_TASK, 두 단계 실패를 안전한 오류로 반환 |
| 기존 Manifest의 리스너 선언 | 수정 적용 | main의 제품 서비스 ComponentName·BIND_NOTIFICATION_LISTENER_SERVICE 확인. 별도 debug 검증 서비스는 등록하지 않음 |
| InMemoryNotificationEventRepository·InsightApplication | 이식하지 않음 | 연결 변경 시 기록 초기화와 이벤트 목록은 현재 기록 정책과 다름. 연결 상태만 별도 소유 |
| 기존 HomeScreen·HomeViewModel·문자열 전체 | 이식하지 않음 | 기존 샘플은 유지하고 debug 확인 화면을 추가 |
| 게시·제거 콜백과 RemovalReason 매핑 | 후속 검토 | 현재 단위에서는 payload 무시. 이후 rawReason·허가·접수 순서는 현재 계약 적용 |

기존 검증 앱은 원본으로 보존한다. 이전 에뮬레이터 결과를 새 기능의 실행 결과로 사용하지 않는다.

## Project Structure

### Documentation (this feature)

spec.md는 기존 명세 연결, 이 파일은 재사용·계획, research.md는 기술 판단,
data-model.md·contracts는 상태/호출 경계, quickstart.md는 구현 후 확인 절차,
tasks.md는 이번 단위의 작업 정의·의존성·완료 기준이다. 개인 완료 상태는 포함하지 않는다.

### Source Code (repository root)

아래는 이번 단위의 파일 배치와 연결 범위다.

- app/src/debug/java/com/team8/notificationinsight/probe/AndroidNotificationAccessPort.kt
- app/src/debug/java/com/team8/notificationinsight/probe/ProbeConnectionState.kt
- app/src/main/java/com/team8/notificationinsight/platform/access/NotificationInsightListener.kt
- app/src/debug/java/com/team8/notificationinsight/probe/NotificationAccessProbeViewModel.kt
- app/src/debug/java/com/team8/notificationinsight/probe/NotificationAccessProbeScreen.kt
- app/src/debug/AndroidManifest.xml
- app/src/debug/res/values/strings.xml
- app/src/debug/java/com/team8/notificationinsight/app/AppEntry.kt: 검증 화면 진입·복귀만 추가
- app/src/main/java/com/team8/notificationinsight/core/model/Results.kt: 설정 열기 실패 코드만 추가
- app/src/testDebug/java/com/team8/notificationinsight/probe/NotificationAccessProbeTest.kt

**Structure Decision**: debug 소스 세트로 격리한다. main Manifest·MainActivity·AppShell·AppContainer에
검증 서비스나 가짜 수집 경로를 연결하지 않는다. release에는 이 리스너를 등록하지 않는다.
설정 열기 실패 코드와 기존 연결 인터페이스 문서의 오류 예시는 일치시킨다.

## 첫 구현 단위의 완료 기준

US1 전체 작업을 연결한 뒤 설정 열기 → 복귀 재조회 → 실제 연결 상태 표시가 동작해야 한다.
권한 허용·서비스 연결이 기존 수집 의사를 ON으로 바꾸면 완료가 아니다.
오류·회전·재시작·release 분리까지 [quickstart](./quickstart.md)로 확인하고 개인 결과는 로컬에 기록한다.
T-05의 앱 목록·이벤트 관측·시계·달력 연결까지 완료한 것으로 표시하지 않는다.
