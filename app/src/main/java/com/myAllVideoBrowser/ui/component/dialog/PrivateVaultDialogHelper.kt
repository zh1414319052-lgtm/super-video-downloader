package com.myAllVideoBrowser.ui.component.dialog

import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.text.InputFilter
import android.text.InputType
import android.widget.LinearLayout
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.myAllVideoBrowser.R
import com.myAllVideoBrowser.util.PrivateVaultManager

object PrivateVaultDialogHelper {

    fun createDeviceCredentialIntent(context: Context): Intent? {
        return try {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            if (km != null && km.isDeviceSecure) {
                @Suppress("DEPRECATION")
                km.createConfirmDeviceCredentialIntent(
                    context.getString(R.string.private_vault_unlock_title),
                    context.getString(R.string.private_vault_unlock_subtitle)
                )
            } else {
                null
            }
        } catch (_: Throwable) {
            null
        }
    }

    fun showSetPinDialog(
        context: Context,
        privateVaultManager: PrivateVaultManager,
        onPinSet: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }

        val pinLayout = TextInputLayout(context).apply {
            hint = context.getString(R.string.private_vault_enter_new_pin)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val pinInput = TextInputEditText(pinLayout.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(PrivateVaultManager.MAX_PIN_LENGTH))
        }
        pinLayout.addView(pinInput)

        val confirmLayout = TextInputLayout(context).apply {
            hint = context.getString(R.string.private_vault_confirm_pin)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            setPadding(0, (12 * density).toInt(), 0, 0)
        }
        val confirmInput = TextInputEditText(confirmLayout.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(PrivateVaultManager.MAX_PIN_LENGTH))
        }
        confirmLayout.addView(confirmInput)

        container.addView(pinLayout)
        container.addView(confirmLayout)

        val dialog = MaterialAlertDialogBuilder(context)
            .setTitle(R.string.private_vault_set_pin_title)
            .setMessage(R.string.private_vault_pin_rule)
            .setView(container)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.all_text_cancel, null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val p1 = pinInput.text?.toString()?.trim() ?: ""
                val p2 = confirmInput.text?.toString()?.trim() ?: ""
                when {
                    !PrivateVaultManager.isValidPinFormat(p1) -> {
                        pinLayout.error = context.getString(R.string.private_vault_pin_rule)
                        confirmLayout.error = null
                    }
                    p1 != p2 -> {
                        pinLayout.error = null
                        confirmLayout.error = context.getString(R.string.private_vault_pin_mismatch)
                    }
                    else -> {
                        if (privateVaultManager.setPin(p1)) {
                            Toast.makeText(
                                context,
                                R.string.private_vault_pin_saved,
                                Toast.LENGTH_SHORT
                            ).show()
                            dialog.dismiss()
                            onPinSet()
                        }
                    }
                }
            }
        }
        dialog.show()
    }

    fun showVerifyPinDialog(
        context: Context,
        privateVaultManager: PrivateVaultManager,
        titleResId: Int = R.string.private_vault_unlock_title,
        onDeviceCredentialRequested: (() -> Unit)? = null,
        onVerified: () -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, (8 * density).toInt(), pad, 0)
        }

        val pinLayout = TextInputLayout(context).apply {
            hint = context.getString(R.string.private_vault_enter_pin)
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val pinInput = TextInputEditText(pinLayout.context).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(PrivateVaultManager.MAX_PIN_LENGTH))
        }
        pinLayout.addView(pinInput)
        container.addView(pinLayout)

        val builder = MaterialAlertDialogBuilder(context)
            .setTitle(titleResId)
            .setView(container)
            .setPositiveButton(R.string.ok, null)
            .setNegativeButton(R.string.all_text_cancel, null)

        val canUseDeviceCredential =
            onDeviceCredentialRequested != null && createDeviceCredentialIntent(context) != null
        if (canUseDeviceCredential) {
            builder.setNeutralButton(R.string.private_vault_use_device_lock) { d, _ ->
                d.dismiss()
                onDeviceCredentialRequested.invoke()
            }
        }

        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val entered = pinInput.text?.toString()?.trim() ?: ""
                if (privateVaultManager.verifyPin(entered)) {
                    dialog.dismiss()
                    onVerified()
                } else {
                    pinLayout.error = context.getString(R.string.private_vault_pin_wrong)
                    pinInput.setText("")
                }
            }
        }
        dialog.show()
    }
}
