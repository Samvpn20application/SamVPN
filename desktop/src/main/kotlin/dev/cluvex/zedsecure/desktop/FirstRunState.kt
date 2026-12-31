package dev.cluvex.zedsecure.desktop

import dev.cluvex.zedsecure.desktop.platform.DesktopLifecycleLog
import dev.cluvex.zedsecure.desktop.platform.DesktopPlatform
import dev.cluvex.zedsecure.desktop.platform.DesktopSettings
import dev.cluvex.zedsecure.domain.model.AppSettings
import dev.cluvex.zedsecure.ui.onboarding.ONBOARDING_VERSION
import dev.cluvex.zedsecure.ui.sam.SAM_INTRO_DONE_KEY

/** Whether this start will show the first-run setup and intro, written to the lifecycle log. */
internal object FirstRunState {
    /** CI only: marks setup and intro done through the same calls their Finish and Done buttons make. */
    private const val SMOKE_FINISH = "SAMVPN_SMOKE_FINISH_FIRST_RUN"

    fun describe(settings: AppSettings): String =
        "setup done=${settings.onboardingVersion >= ONBOARDING_VERSION}, " +
            "intro done=${DesktopPlatform.samPref(SAM_INTRO_DONE_KEY) != null}"

    fun logAtStart(settings: AppSettings) {
        DesktopLifecycleLog.write("first run: ${describe(settings)}")
    }

    fun finishForSmokeTest(settings: DesktopSettings) {
        if (System.getenv(SMOKE_FINISH) != "1") return
        settings.update { it.copy(onboardingVersion = ONBOARDING_VERSION) }
        DesktopPlatform.setSamPref(SAM_INTRO_DONE_KEY, "1")
        DesktopLifecycleLog.write("smoke: first-run setup and intro marked done; now ${describe(settings.settings.value)}")
    }
}
