package org.pimalaya.ui;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.util.List;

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
                    "<ann@x.org>, , <bob@x.org>"
                }) {
            assertEquals(pasted, both, Recipient.parse(pasted));
        }
        assertEquals(
                List.of(new Recipient("Ann Lee", "ann@x.org"), new Recipient("Bob", "bob@x.org")),
                Recipient.parse("Ann Lee <ann@x.org>\nBob <bob@x.org>"));
    }

    @Test
    public void aNameIsOneLineAndSaysMoreThanTheAddress() {
        assertEquals("Bob Bcc: eve@x.org", new Recipient("Bob\r\nBcc: eve@x.org", "b@x.org").name());
        assertEquals(List.of(bare("bob@x.org")), Recipient.parse("Bob@x.org <bob@x.org>"));
        assertEquals(List.of(bare("Bob")), Recipient.parse("Bob <>"));
        assertEquals(List.of(), Recipient.parse(" , <> "));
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
