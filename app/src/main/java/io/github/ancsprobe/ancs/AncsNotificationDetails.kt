package io.github.ancsprobe.ancs

data class AncsNotificationDetails(
    val notificationUid: Long,
    val appIdentifier: String?,
    val title: String?,
    val subtitle: String?,
    val message: String?,
    val messageSize: String?,
    val date: String?,
    val positiveActionLabel: String?,
    val negativeActionLabel: String?,
)
