package com.tonapps.wallet.data.backup.entities

import android.os.Parcelable
import kotlinx.parcelize.Parcelize

@Parcelize
data class BackupEntity(
    val id: Long,
    val source: Source = Source.LOCAL,
    val walletId: String,
    val date: Long,
): Parcelable {

    enum class Source {
        LOCAL
    }
}

fun List<BackupEntity>.latestForWallet(walletId: String): BackupEntity? =
	asSequence().filter { it.walletId == walletId }.maxWithOrNull(compareBy<BackupEntity> { it.date }.thenBy { it.id })
