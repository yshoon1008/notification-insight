# T-05 앱 목록 조회 구현 계획

## Summary

기존 AppCatalogPort·AppDescriptor를 유지한다. Android 조회 어댑터와 중복/표시명 정책은 main, 확인 화면·ViewModel·진입점은 debug에 둔다.

## Technical Context

- 기존 Kotlin·Compose·ViewModel·coroutines·JUnit 사용. 추가 의존성 없음.
- minSdk 26, targetSdk 37. API 33 이상과 이전 조회 API 분기.
- 런처 intent 조회와 같은 queries만 선언. QUERY_ALL_PACKAGES 추가 없음.
- 주입 가능한 IO dispatcher에서 조회·표시명 읽기. 전체 예외는 READ_FAILED, 취소는 전파.
- 패키지별 첫 후보 사용. 자체 패키지·빈 식별자 제외. 표시명 실패/공백은 null, 아이콘 참조는 null.
- 표시명 또는 패키지명의 Locale.ROOT 소문자 값, 패키지명 순서로 정렬.
- ViewModel은 새 요청마다 이전 요청 취소, 요청 세대가 같은 결과만 공개.

## Constitution Check

한 기능·읽기 전용 범위, 기존 계약·샘플 보존, 신규 인증/수집 경로 없음, 개인 실행 기록 로컬 보관을 적용한다.
공식 원본은 수정하지 않는다. 공유 문서에는 완료 체크나 검증 판정을 기록하지 않는다.

## Project Structure

아래 ...는 java/com/team8/notificationinsight이다.

- main/.../platform/catalog/VisibleAppCatalog.kt: 독립적인 조회·필터·표시명·정렬 정책.
- main/.../platform/catalog/AndroidAppCatalogPort.kt: 런처 후보·앱 표시명 변환.
- main/AndroidManifest.xml: 런처 intent queries.
- debug/.../probe/AppCatalogProbeViewModel.kt: 상태·재조회 세대.
- debug/.../probe/AppCatalogProbeScreen.kt: 상태·콜백을 받는 조회 전용 화면.
- debug/.../app/AppEntry.kt: 기존 권한 확인과 구분되는 앱 목록 진입·복귀.
- debug/res/values/strings.xml: 로딩·빈 목록·안전한 오류 문구.
- test/.../platform/catalog/VisibleAppCatalogTest.kt와 testDebug/.../probe/AppCatalogProbeTest.kt: 경계 검증.

기존 AppShell·저장소·release 진입·리스너 payload 처리는 변경하지 않는다.

## 검증 기준

[spec](./spec.md)의 C1~C6, [상태 모델](./data-model.md), [계약](./contracts/catalog.md), [절차](./quickstart.md)를 따른다.
자동 검증은 가짜 입력, Android 조회는 기기 관측으로 구분한다. main 어댑터는 공통 재사용 경계다.
