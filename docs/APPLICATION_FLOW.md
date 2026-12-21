# Application Flow

Routes defined in `app/src/main/java/com/example/MainActivity.kt`:
- First run routes to `onboarding` → `permissions` → `home`.
- Returning runs route directly to `home` (Studio dashboard) with bottom `NavigationBar` (compact) or `NavigationRail` (expanded `>= 600.dp`) switching between `home`, `library`, `diagnostics`, and `settings`.
- Secondary screens: `screen_setup`, `live`, `complete/{mediaId}`, `camera`, `audio`, `player/{mediaId}`, `editor/{mediaId}`, `storage`, `profiles`, `recovery`, `about`.
- Launching from the idle floating overlay or Quick Settings tile passes `FloatingControlService.EXTRA_OPEN_SCREEN_SETUP = true` and navigates straight to `screen_setup` on both cold starts and `onNewIntent`.
