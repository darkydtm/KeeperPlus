package com.tonapps.wallet.data.backup.entities

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupEntityTest {
	@Test
	fun latestForWalletSelectsLatestMatchingRecord() {
		val older = BackupEntity(id = 1, walletId = "wallet", date = 100)
		val latest = BackupEntity(id = 2, walletId = "wallet", date = 200)
		val tied = BackupEntity(id = 4, walletId = "wallet", date = 200)
		val other = BackupEntity(id = 3, walletId = "other", date = 300)
		val backups = listOf(latest, other, older, tied)

		assertEquals(tied, backups.latestForWallet("wallet"))
		assertEquals(other, backups.latestForWallet("other"))
		assertNull(backups.latestForWallet("missing"))
		assertNull(emptyList<BackupEntity>().latestForWallet("wallet"))
		assertEquals(4, backups.size)
	}
}
