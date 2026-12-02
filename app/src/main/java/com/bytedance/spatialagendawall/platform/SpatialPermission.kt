package com.bytedance.spatialagendawall.platform

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

object SpatialPermission {
    const val NAME = "com.picovr.permission.SPATIAL_DATA"
    private val mutableGranted = MutableStateFlow(false)
    val granted = mutableGranted.asStateFlow()

    fun refresh(context: Context) {
        mutableGranted.value = ContextCompat.checkSelfPermission(context, NAME) == PackageManager.PERMISSION_GRANTED
    }

    fun request(context: Context) {
        context.startActivity(Intent(context, SpatialPermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** A permission-only Activity leaves the Stage and its scene alive. */
class SpatialPermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SpatialPermission.refresh(this)
        if (SpatialPermission.granted.value) finish()
        else if (savedInstanceState == null) requestPermissions(arrayOf(SpatialPermission.NAME), 91)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 91) { SpatialPermission.refresh(this); finish() }
    }
}
