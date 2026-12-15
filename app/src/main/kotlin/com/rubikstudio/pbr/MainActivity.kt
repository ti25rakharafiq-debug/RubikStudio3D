package com.rubikstudio.pbr

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.TextView

class MainActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = FrameLayout(this)
        root.setBackgroundColor(Color.parseColor("#0B0D12"))

        val label = TextView(this)
        label.text = getString(R.string.skeleton_ready)
        label.setTextColor(Color.WHITE)
        label.textSize = 18f
        label.gravity = Gravity.CENTER

        val params = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )
        root.addView(label, params)
        setContentView(root)
    }
}
