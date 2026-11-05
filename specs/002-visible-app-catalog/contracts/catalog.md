# 앱 조회 계약

기존 AppCatalogPort.loadVisibleApps(): CommandResult<List<AppDescriptor>>를 구현한다.

- 성공한 빈 조회는 Applied(emptyList), 전체 조회 예외는 Failed(READ_FAILED).
- 개별 표시명 예외는 null, CancellationException은 전파.
- 자체 제외는 실제 applicationContext.packageName 기준.
- 설치 상태의 순간 스냅샷이며 미노출 앱의 설정·기록을 변경하지 않음.
- ViewModel은 포트 사용, Compose는 상태·콜백 사용.
- 진입·전경 복귀·재조회는 새 요청. 이전 요청의 늦은 완료는 현재 화면을 덮어쓰지 않음.
- 선택·저장·수집 시작 명령 없음. 목록 로그·파일 기록 없음.
