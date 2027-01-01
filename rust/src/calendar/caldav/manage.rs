//! # Managing CalDAV calendars
//!
//! The changes of a calendar itself ([`CalendarChange`]) over WebDAV: a new
//! one by `MKCALENDAR` (RFC 4791 section 5.3.1), its name and its color by
//! `PROPPATCH`, its deletion by `DELETE`.
//!
//! A calendar is the user's when its `DAV:owner` (RFC 3744 section 5.1) is
//! the principal signed in and its server does not mark it as shared with
//! them: some answer the sharee as the owner of what they were shared. A
//! deletion reads that again and refuses by itself, whatever the app
//! offered. One of someone else's is left as it is: no property says
//! whether its name and its color are kept per user, nor what a `DELETE`
//! would leave its owner.
//!
//! [`CalendarChange`]: crate::calendar::manage::CalendarChange

use std::pin::pin;

use io_webdav::{
    rfc4791::calendar::{
        CaldavCalendar as DavCalendar, CaldavCalendarPatch, create::caldav_calendar_create,
        delete::caldav_calendar_delete, update::caldav_calendar_update,
    },
    rfc4918::{proppatch::WebdavProppatchOk, send::WebdavSendError},
};
use url::Url;

use crate::{
    calendar::{
        Calendar,
        alarm::uuid,
        caldav::{CalendarHome, into_calendar, same_path},
        manage::CalendarRights,
    },
    client::{
        Host, USER_AGENT,
        http::HttpWay,
        webdav::{IO, Webdav},
    },
    error::{BridgeError, chain, coroutine_error},
};

/// The type a server sharing calendars marks one shared with the user by,
/// in the CalendarServer namespace; their own shared with others is
/// `shared-owner`.
const SHARED: &str = "shared";

/// The precondition RFC 6638 section 4.3 refuses the deletion of the
/// calendar invitations go to by.
const DEFAULT_NEEDED: &str = "default-calendar-needed";

/// The privileges changing a calendar's properties (RFC 3744 section 3): the
/// one doing so and those containing it, which a server may state alone.
const WRITES: [&str; 3] = ["all", "write", "write-properties"];

/// Those deleting it. RFC 3744 reads `unbind` on the parent; servers state
/// it, or `write` which contains it, on the calendar they let go.
const DELETES: [&str; 3] = ["all", "write", "unbind"];

impl<H: Host> Webdav<'_, H> {
    /// Creates a calendar of the user's under a random name of its own,
    /// holding `tasks` alone or events alone, its color a change of its own.
    pub fn create_calendar(
        &mut self,
        base_url: &Url,
        name: &str,
        tasks: bool,
    ) -> Result<Calendar, BridgeError> {
        let home = self.calendar_home(base_url)?;
        let auth = self.auth.authorization()?;
        let component = if tasks { "VTODO" } else { "VEVENT" };
        let calendar = DavCalendar {
            id: uuid(),
            display_name: Some(name.into()),
            components: [component.to_string()].into(),
            ..Default::default()
        };
        let created = {
            let coroutine = pin!(caldav_calendar_create(
                IO,
                &home.url,
                Some(&auth),
                USER_AGENT,
                home.url.path(),
                &calendar,
            ));
            let way = HttpWay::fixed(home.url.as_str());
            self.client.http(way, coroutine)?
        };

        match created {
            Ok(()) => Ok(into_calendar(&home, calendar)),
            Err(
                err @ (WebdavSendError::PropertiesRejected(_) | WebdavSendError::MemberFailures(_)),
            ) => Err(BridgeError::refusal(chain(&err))),
            Err(err) => Err(coroutine_error(&err)),
        }
    }

    /// Renames the calendar at `url`.
    pub fn rename_calendar(&mut self, url: &Url, name: &str) -> Result<(), BridgeError> {
        let patch = CaldavCalendarPatch {
            id: url.path().into(),
            display_name: Some(Some(name.into())),
            ..Default::default()
        };
        self.update_calendar(url, &patch)
    }

    /// Recolors the calendar at `url` with a `#RRGGBB`.
    pub fn recolor_calendar(&mut self, url: &Url, color: &str) -> Result<(), BridgeError> {
        let patch = CaldavCalendarPatch {
            id: url.path().into(),
            color: Some(Some(color.into())),
            ..Default::default()
        };
        self.update_calendar(url, &patch)
    }

    /// Deletes the calendar at `url` and its events, refused unless its
    /// server says it is the user's and lets them.
    pub fn delete_calendar(&mut self, base_url: &Url, url: &Url) -> Result<(), BridgeError> {
        let held = self.list_calendars(base_url)?;
        let held = held.into_iter().find(|held| held.url == url.as_str());
        let rights = held.ok_or_else(|| gone(url))?.rights.unwrap_or_default();
        if !rights.owned {
            let message = "A calendar of someone else's is never deleted";
            return Err(BridgeError::refusal(message));
        }
        if !rights.delete {
            let message = "The server does not say the user may delete this calendar";
            return Err(BridgeError::refusal(message));
        }

        let auth = self.auth.authorization()?;
        let path = url.path();
        let coroutine = pin!(caldav_calendar_delete(
            IO,
            url,
            Some(&auth),
            USER_AGENT,
            path,
            path
        ));
        let deleted = self.client.http(HttpWay::fixed(url.as_str()), coroutine)?;
        deleted.map(|_| ()).map_err(|err| match &err {
            WebdavSendError::HttpStatus { body, .. } if body.contains(DEFAULT_NEEDED) => {
                let message = "The server keeps the calendar invitations go to";
                BridgeError::refusal(message)
            }
            err => coroutine_error(err),
        })
    }

    fn update_calendar(
        &mut self,
        url: &Url,
        patch: &CaldavCalendarPatch,
    ) -> Result<(), BridgeError> {
        let auth = self.auth.authorization()?;
        let coroutine = caldav_calendar_update(IO, url, Some(&auth), USER_AGENT, url.path(), patch);
        accepted(url, &self.client.run(url, coroutine)?)
    }
}

/// What the user may do with a calendar of their home set.
///
/// Whose it is left unsaid, by its owner or by the principal it would be
/// compared with, its name and its color change as far as the privileges let
/// them, and nothing deletes it.
pub fn rights(home: &CalendarHome, calendar: &DavCalendar) -> CalendarRights {
    let owner = calendar.owner.as_deref();
    let owner = owner.filter(|owner| !owner.is_empty() && home.principal.is_some());
    let shared = calendar.types.contains(SHARED);
    let theirs = owner.is_some_and(|owner| is_principal(home, owner)) && !shared;
    let owned = theirs || owner.is_none() && !shared;

    let may = |privileges: [&str; 3]| {
        let held = calendar.privileges.as_ref();
        held.is_none_or(|held| privileges.iter().any(|name| held.contains(*name)))
    };
    let writes = owned && may(WRITES);

    CalendarRights {
        owned,
        rename: writes,
        recolor: writes,
        delete: theirs && may(DELETES),
        ..Default::default()
    }
}

/// Whether an `owner` the home set answered is the principal signed in.
///
/// A relative one names the server that answered, which may be another than
/// the principal's: iCloud's home sets are on hosts of their own.
fn is_principal(home: &CalendarHome, owner: &str) -> bool {
    let Some(principal) = &home.principal else {
        return false;
    };
    home.url.join(owner).is_ok_and(|owner| {
        let known = [principal.origin(), home.url.origin()];
        known.contains(&owner.origin()) && same_path(&owner, principal)
    })
}

/// Checks that a `PROPPATCH` changed each property it asked (RFC 4918
/// section 9.2.1): its 207 is an answer, not an agreement.
///
/// A property refused undid the others. One the answer never names is as
/// unsure as an answer lost: no status.
fn accepted(url: &Url, answer: &WebdavProppatchOk) -> Result<(), BridgeError> {
    let rows = &answer.multistatus.responses;

    let mut statuses = rows.iter().filter_map(|row| row.status);
    if let Some(status) = statuses.find(|status| status / 100 != 2) {
        return Err(match status {
            404 | 410 => gone(url),
            _ => BridgeError::refusal(format!("The server refused the change: {status}")),
        });
    }

    let refused = rows.iter().flat_map(|row| &row.failures);
    let refused: Vec<String> = refused.map(ToString::to_string).collect();
    if !refused.is_empty() {
        let refused = refused.join(", ");
        let message = format!("The server refused the change: {refused}");
        return Err(BridgeError::refusal(message));
    }

    let changed: Vec<&str> = rows
        .iter()
        .flat_map(|row| &row.props)
        .map(|prop| prop.local.as_str())
        .collect();
    match answer.requested.iter().all(|name| changed.contains(name)) {
        true => Ok(()),
        false => Err(format!("The server did not say what became of calendar {url}").into()),
    }
}

fn gone(url: &Url) -> BridgeError {
    BridgeError {
        message: format!("Calendar {url} is gone from the server"),
        status: Some(404),
        ..Default::default()
    }
}

#[cfg(test)]
mod tests;
