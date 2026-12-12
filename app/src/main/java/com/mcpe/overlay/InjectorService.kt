package com.mcpe.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/** Only used for the gesture fallback. AccessibilityService cannot inject KeyEvents into other apps. */
class InjectorService : AccessibilityService() {
    override fun onServiceConnected() { AccessibilityBackend.svc = this }
    override fun onUnbind(intent: Intent?): Boolean { AccessibilityBackend.svc = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}
}
