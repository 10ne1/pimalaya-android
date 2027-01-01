package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;

import org.junit.Test;

import java.util.List;
import java.util.Random;

/** An address field's recipients, as rust/src/mail/recipient.rs has them too. */
public class RecipientTest {
    private static Recipient bare(String address) {
        return new Recipient("", address);
    }

    private static void reads(String field, Recipient... expected) {
        List<Recipient> read = Recipient.parse(field);
        assertEquals(List.of(expected), read);
        assertEquals(field, Recipient.join(read));
    }

    @Test
    public void aFieldReadsBackAsWritten() {
        reads("bob@x.org", bare("bob@x.org"));
        reads(
                "Bob Lee <bob@x.org>, ann@x.org",
                new Recipient("Bob Lee", "bob@x.org"),
                bare("ann@x.org"));
        reads(
                "\"Doe, Jane\" <jane@x.org>, Léa <lea@x.org>",
                new Recipient("Doe, Jane", "jane@x.org"),
                new Recipient("Léa", "lea@x.org"));
        reads(
                "\"The \\\"Big\\\" \\\\ <Box>\" <box@x.org>",
                new Recipient("The \"Big\" \\ <Box>", "box@x.org"));
        reads(
                "Bob <\"a, b\"@x.org>, ann@x.org",
                new Recipient("Bob", "\"a, b\"@x.org"),
                bare("ann@x.org"));
        reads(
                "\"ann@x.org via List\" <list@x.org>",
                new Recipient("ann@x.org via List", "list@x.org"));
        reads("<john doe>", bare("john doe"));
        reads("\"bob, ann@x.org", bare("\"bob"), bare("ann@x.org"));
        reads("<bob, ann@x.org", bare("<bob"), bare("ann@x.org"));
        reads("team:", bare("team:"));
    }

    @Test
    public void aPastedListSplits() {
        List<Recipient> both = List.of(bare("ann@x.org"), bare("bob@x.org"));
        for (String pasted :
                new String[] {
                    "ann@x.org bob@x.org",
                    " ann@x.org;bob@x.org, ",
                    "<ann@x.org>, , <bob@x.org>",
                    "ann@x.org\n<bob@x.org>",
                    "ann@x.org <Ann@x.org>\nbob@x.org <bob@x.org>",
                    "\u0001 <ann@x.org> bob@x.org"
                }) {
            assertEquals(pasted, both, Recipient.parse(pasted));
        }
        assertEquals(
                List.of(new Recipient("Ann Lee", "ann@x.org"), new Recipient("Bob", "bob@x.org")),
                Recipient.parse("Ann Lee <ann@x.org>\nBob <bob@x.org>"));
    }

    /** With no comma between them, the first is not the second's name. */
    @Test
    public void anAddressBeforeANameIsARecipient() {
        List<Recipient> both = List.of(bare("ann@x.org"), new Recipient("Bob Lee", "bob@x.org"));
        for (String parted : new String[] {"\n", "\r\n", " "}) {
            assertEquals(
                    both, Recipient.parse("ann@x.org" + parted + "Bob Lee <bob@x.org>"));
        }
    }

    @Test
    public void aNameIsOneLineAndSaysMoreThanTheAddress() {
        assertEquals("Bob Bcc: eve@x.org", new Recipient("Bob\r\nBcc: eve@x.org", "b@x.org").name());
        assertEquals(List.of(bare("Bob@x.org")), Recipient.parse("Bob@x.org <bob@x.org>"));
        assertEquals(List.of(bare("Bob")), Recipient.parse("Bob <>"));
        assertEquals(List.of(), Recipient.parse(" , <> "));
    }

    /** A chip reads its entry again: one entry, and some entry for any typing. */
    @Test
    public void anEntryReadsBackWhateverWasTyped() {
        for (String typed :
                new String[] {"\",\" <>", "\";\" <>", "\"<>\" <>", "\"Doe, Jane\" <>", "<a b@x.org>"}) {
            List<Recipient> read = Recipient.parse(typed);
            assertEquals(typed, 1, read.size());
            assertEquals(typed, read, Recipient.parse(Recipient.join(read)));
        }
        Random random = new Random(1);
        for (int round = 0; round < 20_000; round++) {
            StringBuilder typed = new StringBuilder();
            for (int length = random.nextInt(9); length >= 0; length--) {
                typed.append("ab@ ,;<>\"\\".charAt(random.nextInt(10)));
            }
            for (Recipient one : Recipient.parse(typed.toString())) {
                assertFalse(typed.toString(), Recipient.parse(one.toString()).isEmpty());
            }
        }
    }

    @Test
    public void aNameIsShownWithoutTheFieldsQuotes() {
        assertEquals(
                "Doe, Jane <jane@x.org>", new Recipient("Doe, Jane", "jane@x.org").shown());
        assertEquals("jane@x.org", bare("jane@x.org").shown());
    }

    @Test(timeout = 5_000)
    public void aLongFieldIsReadAtOnce() {
        assertEquals(
                20_000, Recipient.parse("\"Lee, Ann\" <ann@x.org>, ".repeat(20_000)).size());
        assertEquals(500, Recipient.parse("somebody@example.org ".repeat(500)).size());
    }
}
