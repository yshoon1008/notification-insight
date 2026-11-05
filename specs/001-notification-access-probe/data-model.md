# 상태 모델 연결

기존 [AccessSnapshot·포트](../../app/src/main/java/com/team8/notificationinsight/core/model/Capture.kt)와
[LoadState·AppError](../../app/src/main/java/com/team8/notificationinsight/core/model/Results.kt)를 사용한다.
알림·계정·Room 모델은 추가하지 않는다.

| 대상 | 제약 |
| --- | --- |
| AccessSnapshot.permissionGranted | 기존 Boolean. OS 재조회 결과이며 읽기 실패를 false로 대체하지 않음 |
| ProbeConnectionState.connected | 초기값 false · 프로세스 메모리 전용. 서비스 연결/단절/종료가 갱신하고 화면은 읽기 전용 구독 |
| ProbeUiState.access | `LoadState<AccessSnapshot>`. 진입·전경 복귀 시 재조회, Loading·Content·Error 구분 |
| ProbeUiState.listenerConnected | 서비스 콜백의 현재 사실. 화면 재생성으로 초기화하지 않음 |
| ProbeUiState.settingsLaunchError | AppError 또는 null. 원시 예외·원문 없음 |
| AppCode.SETTINGS_UNAVAILABLE | 안전한 설정 열기 실패 코드. 저장·분석 결과가 아님 |

표시: 권한 확인 중/조회 실패 → 권한 필요 → 권한 허용·연결 대기 → 리스너 연결 확인.
기술 연결 상태와 별개로 수집은 항상 OFF다. 기존 CollectionSnapshot·인증 문맥을 변경하지 않는다.
프로세스 재시작 뒤에는 연결 상태를 복원하지 않고 다음 실제 콜백을 기다린다.
