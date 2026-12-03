# 룰렛 (Android)

스와이프로 돌리고, 스프링 바늘과 걸림 핀으로 서서히 멈추는 룰렛 앱입니다.

## APK 만드는 방법

### 방법 1: Android Studio
1. Android Studio에서 `File > Open`으로 이 폴더를 엽니다.
2. Gradle 동기화가 끝나면 `Build > Build App Bundle(s) / APK(s) > Build APK(s)`를 누릅니다.
3. `app/build/outputs/apk/debug/app-debug.apk`를 휴대폰에 설치합니다.

### 방법 2: GitHub (PC에 개발 도구 없이)
1. GitHub에 새 저장소를 만들고 이 폴더의 파일을 모두 올립니다.
2. `Actions` 탭에서 **Build APK**가 끝나면 `roulette-apk` 아티팩트를 내려받아 설치합니다.

## 조절 포인트 (RouletteView.kt 상단)
- `FRICTION_CONST`, `FRICTION_LINEAR`: 클수록 빨리 멈춤
- `SPRING_K`, `SPRING_C`: 바늘 스프링 강성 / 흔들림 감쇠
- `COUPLING`: 바늘이 핀을 밀어내는 힘 (클수록 마지막에 '턱턱' 걸리는 느낌이 강해짐)
- `MAX_OMEGA`: 최대 회전 속도
