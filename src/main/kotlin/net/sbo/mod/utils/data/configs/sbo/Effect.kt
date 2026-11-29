@file:CommonCode

package net.sbo.mod.utils.data.configs.sbo

import net.sbo.mod.utils.events.annotations.CommonCode
data class Effect(
    var name: String,
    var duration: Double,
    var timeStamp: Long,
    var loggedOff: Boolean
)
