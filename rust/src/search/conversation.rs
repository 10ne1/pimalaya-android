//! # Conversations
//!
//! The app's own threads, joined on every id a message names. SEARCH §9
//! joins a message to its one parent, so a thread breaks where the store
//! lacks a message: one below its window, or in a mailbox not synced. Here
//! two messages naming one id are in one conversation (`conversation`), and
//! what each names is kept in order (`mention`), its tree read from it.
//!
//! A run of the refresh tells which messages it touched and hands over the
//! bodies it reads anyway ([`Chains`]); [`Chains::write`] files them at its
//! end, in the run's transaction. No joining by subject.

use std::collections::{BTreeMap, BTreeSet};

use io_pimdir::{object::PimdirHash, search::refresh::PimdirIndexMessage};
use mime::header::marker::IN_REPLY_TO;
use serde::Serialize;

use crate::{
    error::BridgeError,
    mail::{header_block, references::references},
    search::sql::{Batch, IndexSql, opt_text, query, text},
};

/// What one run saw of the messages it touched.
#[derive(Default)]
pub struct Chains {
    /// What each body read names, by hash.
    bodies: BTreeMap<PimdirHash, Vec<String>>,
    /// The body of each message read, `None` for one held without.
    messages: BTreeMap<String, Option<PimdirHash>>,
    /// The messages no placement holds.
    gone: BTreeSet<String>,
}

/// What a message names before it, oldest first, its direct parent last:
/// its `In-Reply-To` when that names one message, else the last of its
/// `References`, else the first of several `In-Reply-To` ids.
///
/// Several ids beside a `References` are left out: old clients quote an
/// address there, which would join everything its owner ever wrote.
fn chain(references: Vec<String>, replied: Vec<String>) -> Vec<String> {
    let parent = match replied.as_slice() {
        [one] => Some(one.clone()),
        [first, ..] if references.is_empty() => Some(first.clone()),
        _ => None,
    };
    let mut chain = references;
    if let Some(parent) = parent {
        chain.retain(|id| *id != parent);
        chain.push(parent);
    }
    chain
}

impl Chains {
    /// A body the run reads: what its header names.
    pub fn body(&mut self, hash: &PimdirHash, body: &[u8]) {
        let replied = header_block(body).root.header::<IN_REPLY_TO>();
        let named = chain(references(body), replied.unwrap_or_default());
        self.bodies.insert(hash.clone(), named);
    }

    /// Messages the run reads, those it touched among them.
    pub fn messages(&mut self, read: &BTreeMap<String, PimdirIndexMessage>) {
        for (link_id, message) in read {
            match message.presence {
                Some(_) => self.gone.remove(link_id),
                None => self.gone.insert(link_id.clone()),
            };
            self.messages.insert(link_id.clone(), message.hash.clone());
        }
    }

    /// Files what the messages read name, joins the conversations it
    /// connects and drops those nothing holds any more.
    pub fn write(self, sql: &mut impl IndexSql) -> Result<(), BridgeError> {
        let named = self.named(sql)?;
        join(sql, &named)?;

        let mut batch = Batch::default();
        for link_id in &self.gone {
            batch.add("PRUNE_MENTIONS", &[(":link_id", link_id.into())])?;
            batch.add("PRUNE_CONVERSATION", &[(":id", link_id.into())])?;
        }
        batch.run(sql)?;
        Ok(())
    }

    /// What each present message names: by its body where the run read it,
    /// by the store's summary where none is held. One whose body the run
    /// did not read was only looked at, and keeps what it was read to name.
    fn named(&self, sql: &mut impl IndexSql) -> Result<Vec<(String, Vec<String>)>, BridgeError> {
        let mut named = Vec::new();
        let mut batch = Batch::default();
        let mut asked = Vec::new();
        for (link_id, hash) in &self.messages {
            if self.gone.contains(link_id) {
                continue;
            }
            match hash {
                None => {
                    let values = [(":link_id", link_id.into())];
                    asked.push((link_id, batch.add("MESSAGE_MENTIONS", &values)?));
                }
                Some(hash) => {
                    if let Some(chain) = self.bodies.get(hash) {
                        named.push((link_id.clone(), chain.clone()));
                    }
                }
            }
        }
        let answers = batch.run(sql)?;
        for (link_id, handle) in asked {
            let mut references = Vec::new();
            let mut replied = Vec::new();
            for row in answers.rows(handle) {
                match text(row, 0)?.as_str() {
                    "references" => references.push(text(row, 1)?),
                    _ => replied.push(text(row, 1)?),
                }
            }
            named.push((link_id.clone(), chain(references, replied)));
        }
        for (link_id, chain) in &mut named {
            chain.retain(|id| id != link_id);
        }
        Ok(named)
    }
}

/// Writes what each message names and the conversations that connects,
/// read in one round and written in one.
fn join(sql: &mut impl IndexSql, named: &[(String, Vec<String>)]) -> Result<(), BridgeError> {
    let mut batch = Batch::default();
    let mut asked = BTreeMap::new();
    for (link_id, chain) in named.iter().filter(|(_, chain)| !chain.is_empty()) {
        for id in chain.iter().chain([link_id]) {
            if !asked.contains_key(id) {
                asked.insert(id, batch.add("CONVERSATION_OF", &[(":id", id.into())])?);
            }
        }
    }
    let answers = batch.run(sql)?;
    let mut held = BTreeMap::new();
    for (id, handle) in asked {
        if let Some(row) = answers.first(handle) {
            held.insert(id.clone(), text(row, 0)?);
        }
    }

    let mut threads = held.clone();
    let mut merged: BTreeMap<String, String> = BTreeMap::new();
    let mut batch = Batch::default();
    for (link_id, chain) in named {
        let key = [(":link_id", link_id.into())];
        batch.add("REPLACE_MENTIONS", &key)?;
        for (position, id) in chain.iter().enumerate() {
            let values = [
                (":link_id", link_id.into()),
                (":position", (position as i64).into()),
                (":named", id.into()),
            ];
            batch.add("INSERT_MENTION", &values)?;
        }
        let Some(root) = chain.first() else {
            continue;
        };
        let found: BTreeSet<String> = chain
            .iter()
            .chain([link_id])
            .filter_map(|id| threads.get(id))
            .map(|thread| resolved(&merged, thread))
            .collect();
        let into = found.first().unwrap_or(root).clone();
        for thread in found.into_iter().skip(1) {
            merged.insert(thread, into.clone());
        }
        for id in chain.iter().chain([link_id]) {
            threads.entry(id.clone()).or_insert_with(|| into.clone());
        }
    }

    let filed: BTreeSet<&String> = held.values().collect();
    for thread in merged.keys().filter(|thread| filed.contains(thread)) {
        let into = resolved(&merged, thread);
        let values = [(":thread", thread.into()), (":into", into.into())];
        batch.add("MERGE_CONVERSATION", &values)?;
    }
    for (id, thread) in &threads {
        if !held.contains_key(id) {
            let values = [
                (":id", id.into()),
                (":thread", resolved(&merged, thread).into()),
            ];
            batch.add("JOIN_CONVERSATION", &values)?;
        }
    }
    batch.run(sql)?;
    Ok(())
}

/// The conversation a merged one ended up in.
fn resolved(merged: &BTreeMap<String, String>, thread: &str) -> String {
    let mut at = thread;
    while let Some(into) = merged.get(at) {
        at = into;
    }
    at.to_string()
}

/// One held message of a conversation: where it is filed, and what it
/// names before it, oldest first, its direct parent last.
#[derive(Clone, Debug, Default, Eq, PartialEq, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct Member {
    /// Its key.
    pub link_id: String,
    /// The collections holding it.
    pub collections: Vec<String>,
    /// The ids it names.
    pub names: Vec<String>,
}

/// The held messages of the conversation `id` is in, itself alone when it
/// is in none.
pub fn members(sql: &mut impl IndexSql, id: &str) -> Result<Vec<Member>, BridgeError> {
    let mut members: Vec<Member> = Vec::new();
    for row in query(sql, "CONVERSATION_MEMBERS", &[(":id", id.into())])? {
        let (link_id, collection) = (text(&row, 0)?, text(&row, 1)?);
        if members.last().is_none_or(|last| last.link_id != link_id) {
            members.push(Member {
                link_id,
                ..Member::default()
            });
        }
        let Some(member) = members.last_mut() else {
            continue;
        };
        if member.collections.last() != Some(&collection) {
            member.collections.push(collection);
        }
        if member.collections.len() == 1
            && let Some(named) = opt_text(&row, 2)?
        {
            member.names.push(named);
        }
    }
    Ok(members)
}

#[cfg(test)]
mod tests {
    use crate::search::conversation::*;

    fn ids(ids: &[&str]) -> Vec<String> {
        ids.iter().map(|id| id.to_string()).collect()
    }

    #[test]
    fn a_chain_ends_on_the_direct_parent() {
        let of = |references: &[&str], replied: &[&str]| chain(ids(references), ids(replied));
        assert_eq!(of(&["a", "b"], &["b"]), ["a", "b"]);
        assert_eq!(of(&["a", "b", "c"], &["b"]), ["a", "c", "b"]);
        assert_eq!(of(&["a", "b"], &[]), ["a", "b"]);
        assert_eq!(of(&[], &["b"]), ["b"]);
        assert_eq!(of(&["a"], &["b"]), ["a", "b"]);
        assert_eq!(of(&["a"], &["b", "ann@example.org"]), ["a"]);
        assert_eq!(of(&[], &["b", "c"]), ["b"]);
        assert!(of(&[], &[]).is_empty());
    }
}
