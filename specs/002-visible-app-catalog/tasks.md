# 앱 목록 조회 작업 정의

개인 완료 상태는 로컬에만 기록한다. US1 한 단위이며 T-05 전체를 의미하지 않는다.

## Setup·선행

기존 공통 계약·모델·의존성을 유지한다. 파일 배치는 [계획](./plan.md)을 따른다.

## US1 — 조회 확인

- T001 [US1] app/src/test/java/com/team8/notificationinsight/platform/catalog/VisibleAppCatalogTest.kt에 자체 제외·중복·표시명 실패·정렬·전체 오류·빈 목록·취소 기준을 작성한다. C1·C2·C3·C5.
- T002 [US1] app/src/main/java/com/team8/notificationinsight/platform/catalog/VisibleAppCatalog.kt·AndroidAppCatalogPort.kt와 main/AndroidManifest.xml을 구현한다. label은 누락 가능, iconReference는 null. 기존 AppCatalogPort를 사용하고 런처 intent queries만 선언한다. C1·C2·C3·C5.
- T003 [US1] app/src/testDebug/java/com/team8/notificationinsight/probe/AppCatalogProbeTest.kt에 정상·빈 결과·실패·재시도·취소·늦은 이전 결과의 경계를 작성한다. C3·C4.
- T004 [US1] app/src/debug/java/com/team8/notificationinsight/probe/AppCatalogProbeViewModel.kt에 LoadState와 요청 세대·취소를 구현한다. C3·C4·C6.
- T005 [US1] app/src/debug/java/com/team8/notificationinsight/probe/AppCatalogProbeScreen.kt·app/AppEntry.kt·debug/res/values/strings.xml에 조회 전용 진입·복귀를 연결하고 README의 실행 안내를 맞춘다. C1~C6.

## Validation

- T006 빌드·단위 검증·Lint·manifest/DEX 분리와 quickstart의 가상기기 범위를 확인한다. 앱 목록을 기록하지 않고 개인 검증 결과는 로컬에만 보관한다. C1~C6.

## Dependencies

T001 → T002 → T003 → T004 → T005 → T006. 공유 파일 변경이 있어 병행 구현하지 않는다.
프로젝트·공통 계약 재생성, 앱 선택 저장, 다른 T-05 기능은 수행하지 않는다.
