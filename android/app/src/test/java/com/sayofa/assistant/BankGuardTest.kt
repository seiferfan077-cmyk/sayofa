package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankGuardTest {
    @Test fun blocksByVisibleArabicName() {
        assertTrue(BankGuard.isBank("com.example.walletapp", "البنك الأهلي"))
        assertTrue(BankGuard.isBank(null, "بنك مصر"))
        assertTrue(BankGuard.isBank("com.example.x", "مصرف الراجحي"))
    }

    @Test fun blocksByVisibleEnglishName() {
        assertTrue(BankGuard.isBank("com.example.x", "CIB Mobile Banking"))
        assertTrue(BankGuard.isBank("com.example.x", "Banque Misr"))
    }

    @Test fun blocksByPackageSegment() {
        assertTrue(BankGuard.isBank("com.cib.eg.mobile", null))
        assertTrue(BankGuard.isBank("eg.com.nbe.mobile", null))
        assertTrue(BankGuard.isBank("com.qnb.mobile.bank", null))
    }

    @Test fun leavesOrdinaryAppsAlone() {
        assertFalse(BankGuard.isBank("com.whatsapp", "WhatsApp"))
        assertFalse(BankGuard.isBank("com.example.bankapp", "Notes"))
        assertFalse(BankGuard.isBank("com.example.shopping", null))
        assertFalse(BankGuard.isBank(null, null))
    }
}
