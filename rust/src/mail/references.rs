//! # References
//!
//! The messages a message says it follows, its `References` field (RFC 5322
//! §3.6.4), beside the Annex A summary, which keeps its `In-Reply-To` alone.
//!
//! What joins a thread when a message between two others is not on the
//! phone: a parent alone names nothing past the gap, the whole chain does.

use io_pimdir::summary::{
    PimdirDerivation, PimdirSummary, derive,
    mail::{PimdirMailSummary, derive_meta},
};
use mime::header::marker::REFERENCES;

use crate::{
    mail::{derivable, header_block},
    offline::summary::state_references,
};

/// How many ids of a chain are kept: the thread's first, which every branch
/// of it names, then the nearest ones, as RFC 5537 §3.4.4 trims a long one.
const KEPT: usize = 50;

/// The bare ids a message's `References` names, oldest first, each once.
pub fn references(head: &[u8]) -> Vec<String> {
    let stated = header_block(head).root.header::<REFERENCES>();
    let mut ids: Vec<String> = Vec::new();
    for id in stated.unwrap_or_default() {
        let id = id.trim();
        if !id.is_empty() && !ids.iter().any(|known| known == id) {
            ids.push(id.to_string());
        }
    }
    if ids.len() > KEPT {
        ids.drain(1..=ids.len() - KEPT);
    }
    ids
}

/// The summary of a message known by its header fields, its references
/// stated ([`derive_meta`]).
pub fn meta(head: &[u8], size: Option<u64>, attachment: Option<bool>) -> Option<PimdirMailSummary> {
    match derive_meta(head, size, attachment).summary {
        Some(PimdirSummary::Mail(mut summary)) => {
            state_references(&mut summary, references(head));
            Some(summary)
        }
        _ => None,
    }
}

/// What a whole message derives, its references stated, read from its
/// header alone when it nests too deep ([`derivable`]).
pub fn whole(raw: &[u8]) -> Option<PimdirDerivation> {
    let body = derivable(raw);
    let mut derived = derive("message/rfc822", body)?;
    if let Some(PimdirSummary::Mail(summary)) = &mut derived.summary {
        state_references(summary, references(body));
    }
    Some(derived)
}

#[cfg(test)]
mod tests {
    use crate::mail::references::*;

    #[test]
    fn a_chain_is_read_in_order_folded_or_not_each_id_once() {
        let head = b"Message-ID: <d@x>\r\nReferences: <a@x> <b@x>\r\n\t<a@x>\r\n <c@x>\r\n\r\n";
        assert_eq!(references(head), ["a@x", "b@x", "c@x"]);
        assert!(references(b"Message-ID: <d@x>\r\n\r\n").is_empty());
        assert!(references(b"References: \r\n\r\n").is_empty());
    }

    #[test]
    fn a_long_chain_keeps_its_first_and_its_nearest() {
        let ids: Vec<String> = (0..80).map(|at| format!("<{at}@x>")).collect();
        let head = format!("References: {}\r\n\r\n", ids.join("\r\n "));
        let kept = references(head.as_bytes());
        assert_eq!(kept.len(), KEPT);
        assert_eq!(kept[0], "0@x");
        assert_eq!(kept[1], "31@x");
        assert_eq!(kept[KEPT - 1], "79@x");
    }

    /// Stating the references moves neither the key nor the order of a
    /// message.
    #[test]
    fn references_change_no_identity() {
        let raw = b"Message-ID: <d@x>\r\nDate: Sat, 01 Aug 2026 12:00:00 +0000\r\n\
                    References: <a@x>\r\n\r\nbody\r\n";
        let stated = whole(raw).unwrap();
        let plain = derive("message/rfc822", raw).unwrap();
        assert_eq!(stated.link_id, plain.link_id);
        assert_eq!(stated.sort_key, plain.sort_key);
        assert_ne!(stated.summary, plain.summary);
    }
}
