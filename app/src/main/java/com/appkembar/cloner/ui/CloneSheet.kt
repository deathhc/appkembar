package com.appkembar.cloner.ui

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.appkembar.cloner.R
import com.appkembar.cloner.data.CloneEvent
import com.appkembar.cloner.data.CloneRecord
import com.appkembar.cloner.data.CloneRepo
import com.appkembar.cloner.data.InstalledApp
import com.appkembar.cloner.databinding.SheetCloneBinding
import com.appkembar.cloner.engine.CloneEngine
import com.appkembar.cloner.install.InstallManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.launch

/** Bottom sheet that names, builds and installs a clone for [app]. */
object CloneSheet {

    fun show(fragment: Fragment, app: InstalledApp) {
        val ctx = fragment.requireContext()
        val cloneNumber = CloneRepo.nextCloneNumber(app.packageName)
        val clonePackage = CloneRepo.clonePackageFor(app.packageName, cloneNumber)
        val defaultLabel = CloneRepo.defaultCloneLabel(app.label, cloneNumber)

        val dialog = BottomSheetDialog(ctx)
        val b = SheetCloneBinding.inflate(fragment.layoutInflater)
        dialog.setContentView(b.root)
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        dialog.behavior.skipCollapsed = true

        dialog.setOnShowListener {
            val sheet = dialog.findViewById<View>(com.google.android.material.R.id.design_bottom_sheet)
            val dm = ctx.resources.displayMetrics
            sheet?.layoutParams?.let { lp ->
                lp.width = minOf(dm.widthPixels, (540 * dm.density).toInt())
                (lp as? FrameLayout.LayoutParams)?.gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                sheet.layoutParams = lp
            }
        }

        b.sheetIcon.setImageDrawable(app.icon)
        b.sheetAppName.text = "${app.label} • v${app.versionName}"
        b.valueOriginalPkg.text = app.packageName
        b.valueClonePkg.text = clonePackage
        b.valueSize.text = CloneRecord.formatBytes(app.totalBytes)
        b.valueType.text = if (app.splitCount > 0) {
            ctx.getString(R.string.sheet_type_split, app.splitCount)
        } else {
            ctx.getString(R.string.sheet_type_single)
        }
        b.inputLabel.setText(defaultLabel)
        b.inputLabel.setSelection(defaultLabel.length)
        b.inputLabel.doAfterTextChanged { if (b.tilLabel.error != null) b.tilLabel.error = null }
        b.inputLabel.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                b.btnCreate.performClick()
                true
            } else {
                false
            }
        }

        var working = false

        b.btnCreate.setOnClickListener {
            if (working) return@setOnClickListener
            val label = b.inputLabel.text?.toString()?.trim().orEmpty()
            val error = when {
                label.isEmpty() -> ctx.getString(R.string.sheet_label_error_empty)
                label.length > 48 -> ctx.getString(R.string.sheet_label_error_long)
                label == app.label -> ctx.getString(R.string.sheet_label_error_same)
                else -> null
            }
            if (error != null) {
                b.tilLabel.error = error
                return@setOnClickListener
            }
            b.tilLabel.error = null

            working = true
            hideKeyboard(ctx, b.inputLabel.windowToken)
            b.btnCreate.isEnabled = false
            b.btnCreate.text = ctx.getString(R.string.sheet_action_working)
            b.inputLabel.isEnabled = false
            b.progress.isVisible = true
            b.progress.progress = 3
            b.stageText.isVisible = true
            b.stageText.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            b.stageText.text = ctx.getString(R.string.stage_prepare)

            val appContext = ctx.applicationContext
            fragment.viewLifecycleOwner.lifecycleScope.launch {
                val result = runCatching {
                    CloneEngine.createClone(appContext, app, clonePackage, label) { stage ->
                        b.root.post {
                            if (dialog.isShowing) {
                                b.progress.progress = stage.progress
                                b.stageText.text = ctx.getString(stage.messageRes)
                            }
                        }
                    }
                }

                result.onSuccess { out ->
                    val record = CloneRecord(
                        clonePackage = clonePackage,
                        sourcePackage = app.packageName,
                        sourceLabel = app.label,
                        cloneLabel = label,
                        cloneNumber = cloneNumber,
                        versionName = app.versionName,
                        createdAt = System.currentTimeMillis(),
                        baseApk = out.baseApk,
                        splitApks = out.splitApks,
                        totalBytes = out.totalBytes
                    )
                    CloneRepo.add(record)
                    b.progress.progress = 100
                    dialog.dismiss()

                    val started = InstallManager.install(appContext, record)
                    when {
                        started -> CloneRepo.emit(
                            CloneEvent.Message(ctx.getString(R.string.sheet_created_installing), true)
                        )
                        CloneRepo.pendingInstallPackage == record.clonePackage -> CloneRepo.emit(
                            CloneEvent.Message(ctx.getString(R.string.sheet_created_need_permission), true)
                        )
                    }
                }.onFailure { e ->
                    working = false
                    b.btnCreate.isEnabled = true
                    b.btnCreate.text = ctx.getString(R.string.sheet_action)
                    b.inputLabel.isEnabled = true
                    b.progress.isVisible = false
                    b.stageText.isVisible = true
                    b.stageText.setTextColor(ContextCompat.getColor(ctx, R.color.status_err_fg))
                    b.stageText.text = ctx.getString(
                        R.string.sheet_error_generic,
                        e.message ?: e.javaClass.simpleName
                    )
                }
            }
        }

        dialog.show()
    }

    private fun hideKeyboard(context: Context, token: android.os.IBinder?) {
        if (token == null) {
            val window = (context as? android.app.Activity)?.window ?: return
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        } else {
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(token, 0)
        }
    }
}
