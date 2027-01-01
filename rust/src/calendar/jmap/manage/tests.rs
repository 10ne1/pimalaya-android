//! # JMAP calendar management tests
//!
//! Each change sent through [`Calendars::manage`] over a scripted
//! transport: the method calls a server sees, in order, what the bridge
//! refuses to send whatever the app asks, and which calendars are listed.
//!
//! [`Calendars::manage`]: crate::calendar::Calendars::manage

use std::sync::atomic::{AtomicUsize, Ordering};

use serde_json::{Value, from_str, json};

use crate::{
    calendar::{
        Calendar,
        manage::{
            CalendarChanged,
            script::{http, ok, run, send},
        },
    },
    client::script::Step,
    error::{BridgeError, REFUSED},
};

/// The rights of the user on a calendar of their own.
fn all() -> Value {
    json!({ "mayReadItems": true, "mayWriteAll": true, "mayShare": true, "mayDelete": true })
}

/// A base no other call took: a session is cached for the whole process.
fn base() -> String {
    static BASES: AtomicUsize = AtomicUsize::new(0);
    let base = BASES.fetch_add(1, Ordering::Relaxed);
    format!("jmap://managed{base}.example.com/session")
}

/// The session of an account, whose it is and whether it is read only.
fn session(personal: bool, read_only: bool) -> Step {
    let account = json!({
        "name": if personal { "jane@example.com" } else { "bruno@example.com" },
        "isPersonal": personal, "isReadOnly": read_only, "accountCapabilities": {},
    });
    ok(json!({
        "username": "jane@example.com",
        "accounts": { "u1": account },
        "primaryAccounts": { "urn:ietf:params:jmap:calendars": "u1" },
        "capabilities": { "urn:ietf:params:jmap:calendars": {} },
        "apiUrl": "https://managed.example.com/jmap/",
        "downloadUrl": "", "uploadUrl": "", "eventSourceUrl": "", "state": "s1",
    }))
}

fn own() -> Step {
    session(true, false)
}

/// The one method response `name` with `args`.
fn response(name: &str, args: Value) -> Step {
    ok(json!({ "methodResponses": [[name, args, "c0"]], "sessionState": "s1" }))
}

fn get(list: Value) -> Step {
    response(
        "Calendar/get",
        json!({ "accountId": "u1", "state": "s1", "list": list, "notFound": [] }),
    )
}

fn family(rights: Value) -> Step {
    get(json!([{ "id": "family", "name": "Family", "isSubscribed": true, "myRights": rights }]))
}

fn set(answer: Value) -> Step {
    response("Calendar/set", answer)
}

fn updated() -> Step {
    set(json!({ "newState": "s2", "updated": { "family": null } }))
}

/// Sends `change`: what it answered, and each method called with its
/// arguments, the session read left out.
fn jmap(
    change: Value,
    steps: impl IntoIterator<Item = Step>,
) -> (Result<CalendarChanged, BridgeError>, Vec<(String, Value)>) {
    let base = base();
    let mut change = change;
    change["url"] = format!("{base}/u1/family").into();
    let (answered, sent) = send(&base, change, steps);

    let calls = sent.iter().filter(|line| line.starts_with('{'));
    let calls = calls.map(|body| {
        let call = from_str::<Value>(body).unwrap()["methodCalls"][0].take();
        let mut args = call[1].clone();
        assert_eq!(args["accountId"], "u1");
        args.as_object_mut().unwrap().remove("accountId");
        (call[0].as_str().unwrap().to_string(), args)
    });
    (answered, calls.collect())
}

/// Asserts that `change` is refused for good, `steps` its reads alone.
fn refused(change: Value, steps: impl IntoIterator<Item = Step>) {
    let (answered, sent) = jmap(change, steps);
    let err = answered.err().unwrap();

    assert_eq!(err.status, Some(REFUSED));
    assert!(err.refused);
    assert!(
        sent.iter().all(|(method, _)| method == "Calendar/get"),
        "{sent:?}"
    );
}

/// The calendars the account lists.
fn listed(session: Step, list: Value) -> Vec<Calendar> {
    let (listed, _) = run(&base(), [session, get(list)], |calendars| {
        calendars.list_calendars()
    });
    listed.unwrap()
}

/// A created calendar answers where its events go.
#[test]
fn a_calendar_is_created_by_its_name() {
    let base = base();
    let (answered, sent) = send(
        &base,
        json!({ "op": "create", "name": "Family" }),
        [
            own(),
            set(json!({ "newState": "s2", "created": { "c0": { "id": "family" } } })),
        ],
    );
    let calendar = answered.unwrap().calendar.unwrap();

    let body: Value = from_str(&sent[2]).unwrap();
    assert_eq!(
        body["methodCalls"][0][1],
        json!({ "accountId": "u1", "create": { "c0": { "name": "Family" } } })
    );
    assert_eq!(calendar.url, format!("{base}/u1/family"));
    assert_eq!(calendar.name, "Family");
    assert!(calendar.rights.unwrap().owned);
}

/// A name and a color are each sent alone, over nothing else of the
/// calendar.
#[test]
fn a_name_and_a_color_are_each_patched_alone() {
    for (change, patch) in [
        (
            json!({ "op": "rename", "name": "Home" }),
            json!({ "name": "Home" }),
        ),
        (
            json!({ "op": "recolor", "color": "#A670CC" }),
            json!({ "color": "#A670CC" }),
        ),
    ] {
        let (answered, sent) = jmap(change, [own(), updated()]);

        answered.unwrap();
        let update = json!({ "update": { "family": patch } });
        assert_eq!(sent, [("Calendar/set".to_string(), update)]);
    }
}

/// The events go with the calendar, which the server would refuse to
/// destroy otherwise.
#[test]
fn a_calendar_of_the_users_is_deleted_with_its_events() {
    let (answered, sent) = jmap(
        json!({ "op": "delete" }),
        [
            own(),
            family(all()),
            set(json!({ "newState": "s2", "destroyed": ["family"] })),
        ],
    );

    answered.unwrap();
    assert_eq!(
        sent,
        [
            ("Calendar/get".to_string(), json!({ "ids": ["family"] })),
            (
                "Calendar/set".to_string(),
                json!({ "destroy": ["family"], "onDestroyRemoveEvents": true })
            ),
        ]
    );
}

/// The bridge refuses by itself what the page does not offer: the default
/// calendar, someone else's even with the right to delete it, and one the
/// server does not say may be deleted.
#[test]
fn a_calendar_not_the_users_to_delete_is_refused() {
    let delete = json!({ "op": "delete" });
    let default = get(json!([{ "id": "family", "isDefault": true, "myRights": all() }]));

    refused(delete.clone(), [own(), default]);
    refused(delete.clone(), [session(false, false), family(all())]);
    refused(delete.clone(), [session(true, true), family(all())]);
    for rights in [
        json!({}),
        json!({ "mayReadItems": true, "mayShare": true }),
        json!({ "mayReadItems": true, "mayWriteAll": true }),
    ] {
        refused(delete.clone(), [own(), family(rights)]);
    }
}

/// Someone else's calendar leaves the list, never one of the user's, which
/// nothing would show anymore.
#[test]
fn only_someone_elses_calendar_leaves_the_list() {
    let unlist = json!({ "op": "unlist" });
    for (session, rights) in [
        (session(false, false), all()),
        (own(), json!({ "mayReadItems": true })),
    ] {
        let (answered, sent) = jmap(unlist.clone(), [session, family(rights), updated()]);

        answered.unwrap();
        let update = json!({ "update": { "family": { "isSubscribed": false } } });
        assert_eq!(sent[1], ("Calendar/set".to_string(), update));
    }

    refused(unlist.clone(), [own(), family(all())]);
    refused(unlist, [own(), family(json!({}))]);
}

/// A calendar taken off the list stays off it. One of the user's own is
/// listed subscribed or not, and so is one the server says nothing of.
#[test]
fn a_calendar_off_the_list_is_not_listed() {
    let read = json!({ "mayReadItems": true });
    let list = json!([
        { "id": "own", "isSubscribed": false, "myRights": all() },
        { "id": "default", "isSubscribed": false, "isDefault": true, "myRights": read },
        { "id": "unsaid", "isSubscribed": false },
        { "id": "on", "isSubscribed": true, "myRights": read },
        { "id": "off", "isSubscribed": false, "myRights": read },
        { "id": "mute", "myRights": read },
    ]);
    let ids = |calendars: Vec<Calendar>| {
        let ids = calendars.into_iter().map(|calendar| calendar.id);
        ids.collect::<Vec<_>>()
    };

    assert_eq!(
        ids(listed(own(), list.clone())),
        ["own", "default", "unsaid", "on", "mute"]
    );
    assert_eq!(ids(listed(session(false, false), list)), ["on", "mute"]);
}

/// JMAP shares by principal, which the app does not read: nothing is sent,
/// not even the session read.
#[test]
fn people_are_never_asked_of_a_jmap_server() {
    for op in ["people", "share", "role", "unshare"] {
        let change = json!({
            "op": op, "address": "ana@example.net", "person": "ana", "role": "reader",
        });
        let (answered, sent) = jmap(change, []);
        assert_eq!(answered.err().unwrap().status, Some(501), "{op}");
        assert!(sent.is_empty());
    }
}

/// A change whose answer is lost is sent once, and its failure names no
/// status, as does one answered without a word of the calendar: nothing
/// says whether it landed.
#[test]
fn a_lost_answer_sends_nothing_again() {
    let create = json!({ "op": "create", "name": "Family" });
    let rename = json!({ "op": "rename", "name": "Home" });
    let partly = || response("error", json!({ "type": "serverPartialFail" }));
    let mute = || set(json!({ "newState": "s2" }));

    for change in [create, rename] {
        for end in [Step::End, Step::Fail, partly(), mute()] {
            let (answered, sent) = jmap(change.clone(), [own(), end]);
            assert_eq!(answered.err().unwrap().status, None);
            assert_eq!(sent.len(), 1, "{sent:?}");
        }
    }
    for end in [Step::Fail, mute()] {
        let steps = [own(), family(all()), end];
        let (answered, sent) = jmap(json!({ "op": "delete" }), steps);
        assert_eq!(answered.err().unwrap().status, None);
        assert_eq!(sent.len(), 2, "{sent:?}");
    }
}

/// A refusal of the server's names a status, or it would read as an answer
/// lost: 404 for a calendar gone, refused for good otherwise.
#[test]
fn a_refusal_of_the_servers_is_no_lost_answer() {
    let create = json!({ "op": "create", "name": "Family" });
    let rename = json!({ "op": "rename", "name": "Home" });
    let delete = json!({ "op": "delete" });
    let item = |kind: &str| json!({ "type": kind, "description": "Said" });

    for (change, steps, status) in [
        (
            create,
            vec![
                own(),
                set(json!({ "notCreated": { "c0": item("overQuota") } })),
            ],
            REFUSED,
        ),
        (
            rename.clone(),
            vec![
                own(),
                set(json!({ "notUpdated": { "family": item("forbidden") } })),
            ],
            REFUSED,
        ),
        (
            rename.clone(),
            vec![
                own(),
                set(json!({ "notUpdated": { "family": item("notFound") } })),
            ],
            404,
        ),
        (
            rename.clone(),
            vec![own(), response("error", item("accountReadOnly"))],
            REFUSED,
        ),
        (
            rename,
            vec![own(), http(403, r#"{"type":"about:blank","status":403}"#)],
            403,
        ),
        (
            delete.clone(),
            vec![
                own(),
                family(all()),
                set(json!({ "notDestroyed": { "family": item("forbidden") } })),
            ],
            REFUSED,
        ),
        (delete, vec![own(), get(json!([]))], 404),
    ] {
        let (answered, _) = jmap(change, steps);
        assert_eq!(answered.err().unwrap().status, Some(status));
    }
}

/// What the page offers, read off the listing.
#[test]
fn the_rights_follow_whose_the_calendar_is() {
    let list = || {
        json!([
            { "id": "default", "isDefault": true, "isSubscribed": true, "myRights": all() },
            { "id": "family", "isSubscribed": true, "myRights": all() },
            { "id": "shared", "isSubscribed": true, "myRights": { "mayReadItems": true } },
            { "id": "unsaid" },
        ])
    };
    let rights = |session| {
        let calendars = listed(session, list()).into_iter();
        let rights = calendars.map(|calendar| calendar.rights.unwrap());
        <[_; 4]>::try_from(rights.collect::<Vec<_>>()).unwrap()
    };

    let [default, family, shared, unsaid] = rights(own());
    assert!(default.owned && default.primary && !default.delete && !default.unlist);
    assert!(family.owned && family.delete && !family.unlist && !family.share);
    assert!(family.rename && family.recolor);
    assert!(!shared.owned && shared.unlist && shared.rename && shared.recolor);
    assert!(!shared.delete && !shared.share);
    assert_eq!(shared.owner, None);
    assert!(unsaid.owned && !unsaid.delete && !unsaid.unlist);

    let [default, family, ..] = rights(session(false, false));
    assert!(!default.delete && !default.unlist);
    assert!(!family.owned && !family.delete && family.unlist);
    assert_eq!(family.owner.as_deref(), Some("bruno@example.com"));

    for right in rights(session(true, true)) {
        assert!(!right.rename && !right.recolor && !right.delete && !right.unlist);
    }
}
