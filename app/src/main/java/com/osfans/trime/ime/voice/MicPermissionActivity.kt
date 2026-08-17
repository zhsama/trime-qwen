/*
 * SPDX-FileCopyrightText: 2026 zhsama
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ime.voice

import android.Manifest
import android.app.Activity
import android.os.Bundle
import androidx.core.app.ActivityCompat
import com.osfans.trime.util.toast

class MicPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        if (grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            toast("已允许麦克风，请再点一次语音")
        } else {
            toast("需要麦克风权限才能语音输入")
        }
        finish()
    }
}
