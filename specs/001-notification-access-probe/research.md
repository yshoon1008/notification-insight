# 기술 판단과 재사용 근거

| 결정 | 근거 | 검토한 대안 |
| --- | --- | --- |
| debug 전용 권한·연결 확인 | 인증 전 개인 알림을 접수하지 않고 OS 연결 경로부터 검증 가능 | 기존 전체 이벤트 저장소 이식은 기록 초기화·UID/허가 정책 차이로 제외 |
| 권한과 연결을 별도 상태로 표시 | OS 권한 승인과 onListenerConnected 수신은 다른 사실 | 권한 허용만으로 연결/수집 중 표시는 제외 |
| 연결 상태는 프로세스 소유 | 화면 재생성 때 실제 연결 사실을 초기화하지 않음 | ViewModel마다 별도 connected 생성은 제외 |
| 컴포넌트 단위로 권한 확인 | 기존 패키지 단위 검사는 여러 리스너가 생기면 대상 서비스 권한을 구별하지 못함 | getEnabledListenerPackages 결과만 직접 사용하지 않음 |
| API 27 이상은 공식 서비스별 권한 API | NotificationManager.isNotificationListenerAccessGranted(ComponentName) 사용 | minSdk 상향·의존성 업그레이드는 하지 않음 |
| API 26은 AndroidX의 설정 읽기 패턴 참고 | enabled_notification_listeners를 읽고 ComponentName 목록에서 정확히 대상 서비스 비교. null/빈 값은 미허용, 읽기 예외는 조회 오류 | 패키지 포함만 확인하는 판정은 제외 |
| 설정 열기는 단계별 fallback | 알림 접근 설정, 실패하면 일반 설정. 모두 실패하면 SETTINGS_UNAVAILABLE 반환 | 두 번째 예외로 앱 종료하거나 설정 열기를 권한 승인으로 취급하지 않음 |

API 26의 직접 컴포넌트 비교는 AndroidX의 설정 읽기·파싱 패턴을 근거로 한 이 기능의 구현 결정이다.
공통 NotificationAccessPort 시그니처는 유지하고 설정을 열 수 없는 경우의 제어된 오류 코드만 추가한다.
원문·UID·키·알림 payload는 이 검증 경로에서 다루지 않는다.

공식 근거:
- [리스너 등록·연결 콜백](https://developer.android.com/reference/android/service/notification/NotificationListenerService)
- [서비스별 접근 승인 API·API 27](https://developer.android.com/reference/android/app/NotificationManager#isNotificationListenerAccessGranted(android.content.ComponentName))
- [AndroidX 패키지 단위 확인 API](https://developer.android.com/reference/androidx/core/app/NotificationManagerCompat#getEnabledListenerPackages(android.content.Context))
- [AndroidX 설정 읽기 구현](https://android.googlesource.com/platform/frameworks/support/+/f82200123a365205ce2af67df269fb1dc56b55bb/core/core/src/main/java/androidx/core/app/NotificationManagerCompat.java)

이 문서는 기술 선택의 근거를 정의하며 개인 기기 실행 결과는 포함하지 않는다.
