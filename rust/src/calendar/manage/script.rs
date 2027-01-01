//! # Scripted calendar changes
//!
//! What the management tests of each backend share: a change sent through
//! [`Calendars::manage`] over a scripted transport, what it answered and
//! the requests its server saw.

use serde_json::{Value, from_str, from_value, json};

use crate::{
    account::AccountJson,
    calendar::{
        Calendars,
        manage::{CalendarChange, CalendarChanged},
    },
    client::{
        Client,
        script::{Script, Step, answer},
    },
    error::BridgeError,
};

/// An HTTP answer of `status` carrying `body`.
pub fn http(status: u16, body: &str) -> Step {
    answer(&format!(
        "HTTP/1.1 {status} Said\r\ncontent-type: application/json\r\n\
         content-length: {}\r\n\r\n{body}",
        body.len()
    ))
}

pub fn ok(body: Value) -> Step {
    http(200, &body.to_string())
}

pub fn done() -> Step {
    answer("HTTP/1.1 204 No Content\r\n\r\n")
}

/// Runs `verb` on the calendars of the account at `base` over `steps`: what
/// it answered, and the requests sent, a method with its path then the body
/// where there is one.
pub fn run<T>(
    base: &str,
    steps: impl IntoIterator<Item = Step>,
    verb: impl FnOnce(&mut Calendars<'_, Script>) -> T,
) -> (T, Vec<String>) {
    let account = json!({ "baseUrl": base, "login": "", "secret": "token" });
    let account: AccountJson = from_str(&account.to_string()).unwrap();
    let account = account.account();
    let script = Script::new("");
    script.then(steps);

    let mut client = Client::new(script.clone());
    let answered = verb(&mut Calendars {
        client: &mut client,
        account: &account,
    });

    let lines = script.seen().into_iter().filter_map(|line| {
        let request = line.strip_suffix(" HTTP/1.1").map(|line| {
            line.replace("/calendar/v3", "")
                .replace("/v1.0", "")
                .replace("%40", "@")
        });
        let body = line.starts_with('{') || line.starts_with("<?xml");
        request.or_else(|| body.then_some(line))
    });
    (answered, lines.collect())
}

/// Sends `change` to the account at `base`, as [`run`].
pub fn send(
    base: &str,
    change: Value,
    steps: impl IntoIterator<Item = Step>,
) -> (Result<CalendarChanged, BridgeError>, Vec<String>) {
    let change: CalendarChange = from_value(change).unwrap();
    run(base, steps, |calendars| calendars.manage(&change))
}
