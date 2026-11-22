# 권한·연결 확인 계약

기준은 [기존 NotificationAccessPort](../../../app/src/main/java/com/team8/notificationinsight/core/contract/PlatformPorts.kt)다.
공통 함수 시그니처·AccessSnapshot 필드는 변경하지 않는다.

| 경계 | 계약 |
| --- | --- |
| readAccessState | main manifest의 NotificationInsightListener ComponentName 승인 확인. 실제 수집과 개발 확인이 같은 컴포넌트를 사용하며 조회 예외는 READ_FAILED로 표시 |
| openAccessSettings | applicationContext의 NEW_TASK로 접근 설정 열기, 실패하면 일반 설정. 두 번째 실패는 Failed(SETTINGS_UNAVAILABLE) |
| 설정 열기 Applied | 설정 화면을 열었다는 의미. 권한 허용·리스너 연결·수집 시작의 성공이 아님 |
| 서비스 연결 | onListenerConnected는 true, onListenerDisconnected/onDestroy는 false. 초기값 false · 프로세스 메모리 전용 |
| UI 복귀·회전 | 복귀 시 권한 재조회, 회전은 프로세스 연결 상태를 보존. 뒤로 가기는 샘플로 복귀 |
| 게시·제거 콜백 | 개발 확인 화면은 수집을 시작하지 않음. 공통 제품 리스너의 원문 전달은 실제 인증·권한·선택·명시적 시작·저장 준비 조건을 따름 |
| 기존 앱 상태 | 가짜 UID·CapturePermit을 만들지 않고 NotificationCapturePort·CollectionController에 이벤트를 제출하지 않음 |
| 등록 범위 | BIND_NOTIFICATION_LISTENER_SERVICE·exported=false인 제품 서비스 1개를 main에 등록. 개발 확인 UI·샘플만 debug에 두고 별도 검증 서비스는 등록하지 않음 |

ViewModel은 포트와 읽기 전용 연결 상태를 사용하고 Compose는 상태·콜백만 사용한다.
취소 예외를 일반 오류로 바꾸지 않으며 설정/조회 실패는 원시 예외 없이 안전한 코드로 전달한다.
서비스 클래스의 namespace와 실제 applicationId가 다르므로 ComponentName·manifest의 실제 클래스 일치를 확인한다.
