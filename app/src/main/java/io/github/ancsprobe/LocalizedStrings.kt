package io.github.ancsprobe

import android.content.Context
import androidx.annotation.StringRes

internal fun interface LocalizedStrings {
    operator fun invoke(@StringRes resource: Int, vararg arguments: Any): String
}

internal fun Context.localizedStrings(): LocalizedStrings =
    LocalizedStrings { resource, arguments -> getString(resource, *arguments) }
