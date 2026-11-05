# 기술 선택 근거

| 결정 | 이유 |
| --- | --- |
| MAIN·LAUNCHER 조회와 같은 queries 선언 | 런처 앱 범위를 명시하고 광범위 가시성 권한을 요구하지 않음 |
| API 33 이상 ResolveInfoFlags, 이전 int flags | minSdk 유지 |
| 주입 가능한 IO dispatcher | 주 스레드 블로킹 방지·독립 입력 검증 |
| 패키지 중복 제거·앱 표시명 사용 | 여러 실행 액티비티를 한 앱으로 표시 |
| 표시명 실패는 null, 전체 실패는 READ_FAILED | 정보 누락과 조회 실패 구분 |
| 아이콘 참조 null | 선택 필드로 유지하고 조회 범위 제한 |

공식 근거:

- [필요한 패키지 가시성 선언](https://developer.android.com/training/package-visibility/declaring)
- [PackageManager 조회 API](https://developer.android.com/reference/android/content/pm/PackageManager)
- [주 스레드 안전성·dispatcher 주입](https://developer.android.com/kotlin/coroutines/coroutines-best-practices)
- [PackageItemInfo 표시명](https://developer.android.com/reference/android/content/pm/PackageItemInfo)

자체 제외·중복 제거·표시명 실패 처리는 이 기능의 구현 정책이다. 모든 설치 앱이 보인다고 해석하지 않는다.
