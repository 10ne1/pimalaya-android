//! # Recipients
//!
//! The recipients of one address field as the composer spells them: an
//! address alone or `Name <address>`, comma separated, a name holding any of
//! the list's own characters in quotes. `Recipient` in the app's Java reads
//! and writes the same.
//!
//! Plain text, not a header's value: a name is as its reader sees it, and
//! [`Recipient::words`] encodes it for a header.

use std::fmt;

use mime::{header::marker::TO, tree::cst::MimeCst};

use crate::mail::compose::{encode_words, encoded_words};

/// One recipient: whom a header names, and where it goes.
#[derive(Clone, Debug, PartialEq)]
pub struct Recipient {
    /// The display name, decoded, on one line; empty when there is none.
    pub name: String,
    /// The address, or what was typed so far of one.
    pub address: String,
}

impl Recipient {
    /// A recipient under a name, dropped when it only repeats the address.
    ///
    /// The name may come from another's message: its line breaks and control
    /// characters go, as they would start a header of their own.
    pub fn new(name: &str, address: &str) -> Self {
        let name = name
            .split(|character: char| character.is_whitespace() || character.is_control())
            .filter(|word| !word.is_empty())
            .collect::<Vec<_>>()
            .join(" ");
        let address = address.trim().to_string();
        Self {
            name: match name.eq_ignore_ascii_case(&address) {
                true => String::new(),
                false => name,
            },
            address,
        }
    }

    /// The recipients of one field, blanks dropped.
    pub fn parse(field: &str) -> Vec<Self> {
        let mut recipients = Vec::new();
        let mut rest = field;
        while !rest.is_empty() {
            let end = find(rest, ',').unwrap_or(rest.len());
            let entry = rest[..end].trim();
            if !entry.is_empty() {
                recipients.push(Self::one(entry));
            }
            rest = rest.get(end + 1..).unwrap_or_default();
        }
        recipients
    }

    /// One entry of a field, already trimmed.
    fn one(entry: &str) -> Self {
        let named = entry
            .strip_suffix('>')
            .and_then(|entry| Some((entry, find(entry, '<')?)));
        match named {
            Some((entry, open)) => Self::new(&unquoted(&entry[..open]), &entry[open + 1..]),
            None => Self::new("", entry),
        }
    }

    /// The recipient as the words its header folds between.
    ///
    /// A non-ASCII address goes encoded, which no angle brackets may hold, so
    /// without its name.
    pub fn words(&self) -> Vec<String> {
        if self.name.is_empty() || !self.address.is_ascii() {
            return encode_words(&self.address);
        }
        let mut words = phrase(&self.name);
        words.extend(
            format!("<{}>", self.address)
                .split_whitespace()
                .map(str::to_string),
        );
        words
    }
}

impl Recipient {
    /// Whether its header names this very address and no other, or none at
    /// all, which the submission refuses.
    pub fn kept(&self) -> bool {
        let header = format!("To: {}\r\n\r\n", self.words().join(" "));
        let Some(list) = MimeCst::parse(header.as_bytes()).root.header::<TO>() else {
            return false;
        };
        let mut read = list.mailboxes();
        match (read.next(), read.next()) {
            (Some(only), None) => only
                .address
                .as_ref()
                .is_none_or(|address| *address == self.address),
            _ => false,
        }
    }
}

impl fmt::Display for Recipient {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        let Self { name, address } = self;
        if name.is_empty() {
            return match address.contains(char::is_whitespace) {
                true => write!(f, "<{address}>"),
                false => f.write_str(address),
            };
        }
        match name.contains(['"', '\\', ',', ';', '<', '>', '@']) {
            true => write!(f, "{} <{address}>", quoted(name)),
            false => write!(f, "{name} <{address}>"),
        }
    }
}

/// A display name as a header's phrase (RFC 5322 section 3.2.5): bare words
/// where they are atoms, else a quoted string, else encoded words, which no
/// quoted string may hold (RFC 2047 section 5).
fn phrase(name: &str) -> Vec<String> {
    let atoms = name
        .split(' ')
        .filter(|word| word.is_ascii())
        .all(|word| word.bytes().all(atomic));
    match (name.contains("=?"), name.is_ascii(), atoms) {
        (true, _, _) | (_, false, false) => encoded_words(name),
        (_, _, true) => encode_words(name),
        (_, true, false) => quoted(name).split(' ').map(str::to_string).collect(),
    }
}

/// Whether a byte is an atom's (RFC 5322 section 3.2.3).
fn atomic(byte: u8) -> bool {
    byte.is_ascii_alphanumeric() || b"!#$%&'*+-/=?^_`{|}~".contains(&byte)
}

/// A name in quotes, its own quotes and backslashes escaped.
fn quoted(name: &str) -> String {
    format!("\"{}\"", name.replace('\\', "\\\\").replace('"', "\\\""))
}

/// A name with its quotes gone and its escapes undone.
fn unquoted(name: &str) -> String {
    let mut text = String::with_capacity(name.len());
    let mut characters = name.chars();
    while let Some(character) = characters.next() {
        match character {
            '"' => {}
            '\\' => text.extend(characters.next()),
            _ => text.push(character),
        }
    }
    text
}

/// Where `wanted` first stands outside quotes; a quote nothing closes is a
/// character like any other.
fn find(text: &str, wanted: char) -> Option<usize> {
    let mut at = 0;
    while let Some(character) = text[at..].chars().next() {
        if character == wanted {
            return Some(at);
        }
        at += character.len_utf8();
        if character == '"' {
            at += closing(&text[at..]).unwrap_or(0);
        }
    }
    None
}

/// Past the quote closing a text that follows an opening one.
fn closing(text: &str) -> Option<usize> {
    let mut escaped = false;
    for (at, byte) in text.bytes().enumerate() {
        match byte {
            _ if escaped => escaped = false,
            b'\\' => escaped = true,
            b'"' => return Some(at + 1),
            _ => {}
        }
    }
    None
}

#[cfg(test)]
mod tests {
    use crate::mail::recipient::*;

    #[test]
    fn a_field_reads_back_as_written() {
        for (field, expected) in [
            ("bob@x.org", vec![("", "bob@x.org")]),
            (
                "Bob Lee <bob@x.org>, ann@x.org",
                vec![("Bob Lee", "bob@x.org"), ("", "ann@x.org")],
            ),
            (
                "\"Doe, Jane\" <jane@x.org>, Léa <lea@x.org>",
                vec![("Doe, Jane", "jane@x.org"), ("Léa", "lea@x.org")],
            ),
            (
                "\"The \\\"Big\\\" \\\\ <Box>\" <box@x.org>",
                vec![("The \"Big\" \\ <Box>", "box@x.org")],
            ),
            (
                "Bob <\"a, b\"@x.org>, ann@x.org",
                vec![("Bob", "\"a, b\"@x.org"), ("", "ann@x.org")],
            ),
            (
                "\"ann@x.org via List\" <list@x.org>",
                vec![("ann@x.org via List", "list@x.org")],
            ),
            ("<john doe>", vec![("", "john doe")]),
            ("\"bob, ann@x.org", vec![("", "\"bob"), ("", "ann@x.org")]),
            ("team:", vec![("", "team:")]),
        ] {
            let read = Recipient::parse(field);
            let found: Vec<_> = read
                .iter()
                .map(|one| (one.name.as_str(), one.address.as_str()))
                .collect();
            assert_eq!(found, expected, "{field}");
            let written: Vec<_> = read.iter().map(Recipient::to_string).collect();
            assert_eq!(written.join(", "), field);
        }
    }

    #[test]
    fn blanks_and_a_name_repeating_its_address_are_dropped() {
        assert_eq!(Recipient::parse("  ,  ,"), []);
        assert_eq!(
            Recipient::parse("Bob@x.org <bob@x.org>"),
            [Recipient::new("", "bob@x.org")]
        );
    }

    #[test]
    fn a_name_stays_on_its_line() {
        let sly = Recipient::new("Bob\r\nBcc: eve@x.org\0", "bob@x.org");
        assert_eq!(sly.name, "Bob Bcc: eve@x.org");
    }
}
