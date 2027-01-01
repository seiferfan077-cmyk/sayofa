package com.sayofa.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one banned category, on the web as on the phone. A wrong block costs a shop that can be reached another way;
 * a wrong pass means the agent touches a bank, so the words are chosen to err on the side of blocking.
 */
class BankGuardTest {

    @Test fun aBankSiteIsRecognisedByItsHost() {
        assertTrue(BankGuard.isBankSite("https://www.cibeg.com/online"))
        assertTrue(BankGuard.isBankSite("https://www.nbe.com.eg/"))
        assertTrue(BankGuard.isBankSite("https://online.bankofamerica.com/"))
        assertTrue(BankGuard.isBankSite("https://mybank.example.com/login"))
        assertTrue(BankGuard.isBankSite("https://www.banquemisr.com/ar"))
        assertTrue(BankGuard.isBankSite("https://m.qnbalahli.com/"))
    }

    @Test fun anOrdinaryShopIsNotABank() {
        assertFalse(BankGuard.isBankSite("https://www.noon.com/eg/"))
        assertFalse(BankGuard.isBankSite("https://www.amazon.eg/"))
        assertFalse(BankGuard.isBankSite("https://duckduckgo.com/?q=bank"))
        assertFalse(BankGuard.isBankSite("https://www.jumia.com.eg/banking-offers"))
        assertFalse(BankGuard.isBankSite("not a url"))
        assertFalse(BankGuard.isBankSite(""))
    }

    @Test fun thePathAndQueryAreNotWhatDecides() {
        // A shop's page that merely talks about banks is still a shop.
        assertFalse(BankGuard.isBankSite("https://shop.example.com/bank-holiday-sale?bank=1"))
        assertTrue(BankGuard.isBankSite("https://bank.example.com/holiday-sale"))
    }
}
