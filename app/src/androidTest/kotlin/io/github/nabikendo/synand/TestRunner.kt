package io.github.nabikendo.synand

import android.app.Application
import androidx.test.runner.AndroidJUnitRunner
import io.github.nabikendo.synand.next.NextPrefs

/** Começa com a apresentação já vista; o teste dela a pede de volta. */
class TestRunner : AndroidJUnitRunner() {
    override fun callApplicationOnCreate(app: Application) {
        super.callApplicationOnCreate(app)
        NextPrefs.putBoolean(app, "onboarding_done", true)
    }
}
