# 상태와 데이터

AppDescriptor(packageName, label, iconReference)를 재사용한다. 식별자는 비어 있지 않은 패키지명, label은 누락 가능, iconReference는 이번 범위에서 null이다.
내부 후보는 패키지명과 지연 표시명 읽기 함수만 가진다. Android 타입을 공통 모델로 노출하지 않는다.

화면은 LoadState<List<AppDescriptor>>를 사용한다. Loading → Content 또는 Error, 재조회는 Loading부터 시작한다.
오류는 AppError(READ_FAILED, retryable=true)이며 원시 예외·앱 목록을 포함하지 않는다.
요청 세대는 ViewModel 메모리에서만 증가하며 저장 설정·인증·수집 상태를 변경하지 않는다.
