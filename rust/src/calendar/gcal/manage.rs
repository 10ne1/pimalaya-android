//! # Managing Google calendars
//!
//! The changes of a calendar itself ([`CalendarChange`]): its own name
//! through `calendars`, the user's name and color for it through
//! `calendarList`, the people it is shared with through `acl`.
//!
//! Google lets a manager delete what another user owns, so every change
//! that cannot be taken back reads first whose the calendar is
//! ([`Standing`]) and refuses by itself, whatever the app offered. Owned
//! means the primary calendar, or one whose `dataOwner` is the account's
//! address: the `owner` role alone is a manager's.
//!
//! [`CalendarChange`]: crate::calendar::manage::CalendarChange

use io_gcal::v3::rest::{
    acl::{
        GcalAccessRole, GcalAclRule, GcalAclScope, GcalAclScopeType,
        delete::gcal_acl_rule_delete,
        get::gcal_acl_rule_get,
        insert::gcal_acl_rule_insert,
        list::{GcalAclRuleListParams, gcal_acl_rule_list},
        patch::gcal_acl_rule_patch,
    },
    calendar_list::{
        GcalCalendarListEntry, delete::gcal_calendar_list_entry_delete,
        get::gcal_calendar_list_entry_get, patch::gcal_calendar_list_entry_patch,
    },
    calendars::{
        GcalCalendar, delete::gcal_calendar_delete, insert::gcal_calendar_insert,
        patch::gcal_calendar_patch,
    },
};

use crate::{
    calendar::{
        Calendar,
        gcal::{Gcal, IO, gcal_calendar},
        manage::{CalendarPerson, CalendarRights},
    },
    client::{Auth, Host},
    error::BridgeError,
};

/// The domain of the ids Google mints, which are nobody's address: a
/// secondary calendar's, a holiday's, an imported one's.
const MINTED: &str = ".calendar.google.com";

impl<H: Host> Gcal<'_, H> {
    /// Creates a calendar of the user's, `calendars.insert` taking no color.
    pub fn create_calendar(&mut self, name: &str) -> Result<Calendar, BridgeError> {
        let auth = Auth::bearer(self.token);
        let calendar = GcalCalendar {
            summary: Some(name.into()),
            ..Default::default()
        };
        let created = self.run(gcal_calendar_insert(IO, &auth, &calendar))?;

        let owner = created.data_owner.clone();
        let entry = GcalCalendarListEntry {
            id: created.id,
            summary: created.summary,
            access_role: Some(GcalAccessRole::Owner),
            data_owner: created.data_owner,
            ..Default::default()
        };
        gcal_calendar(entry, owner.as_deref())
            .ok_or_else(|| "Google created a calendar without an id".into())
    }

    /// Renames a calendar: its own name when it is the user's, else the name
    /// the user alone gives it (`summaryOverride`). One the user gave their
    /// own calendar would hide its new name, so it follows.
    pub fn rename_calendar(&mut self, calendar: &str, name: &str) -> Result<(), BridgeError> {
        if name.trim().is_empty() {
            return Err(BridgeError::refusal("A calendar needs a name"));
        }

        let standing = self.standing(calendar)?;
        let auth = Auth::bearer(self.token);
        if standing.owned() {
            let patch = GcalCalendar {
                summary: Some(name.into()),
                ..Default::default()
            };
            self.run(gcal_calendar_patch(IO, &auth, calendar, &patch))?;
            if standing.entry.summary_override.is_none() {
                return Ok(());
            }
        }

        let patch = GcalCalendarListEntry {
            summary_override: Some(name.into()),
            ..Default::default()
        };
        let coroutine = gcal_calendar_list_entry_patch(IO, &auth, calendar, &patch, None);
        self.run(coroutine).map(drop)
    }

    /// Recolors a calendar on the user's list, with the black or white
    /// Google asks beside it.
    pub fn recolor_calendar(&mut self, calendar: &str, color: &str) -> Result<(), BridgeError> {
        let Some(foreground) = foreground(color) else {
            let message = format!("{color} is no #RRGGBB color");
            return Err(BridgeError::refusal(message));
        };

        let auth = Auth::bearer(self.token);
        let patch = GcalCalendarListEntry {
            background_color: Some(color.into()),
            foreground_color: Some(foreground.into()),
            ..Default::default()
        };
        let coroutine = gcal_calendar_list_entry_patch(IO, &auth, calendar, &patch, Some(true));
        self.run(coroutine).map(drop)
    }

    /// Deletes a calendar for everyone, refused on the primary one and on
    /// one Google does not say is the user's.
    pub fn delete_calendar(&mut self, calendar: &str) -> Result<(), BridgeError> {
        let rights = self.standing(calendar)?.rights();
        if rights.primary {
            return Err(BridgeError::refusal(
                "The primary calendar is never deleted",
            ));
        }
        if !rights.delete {
            let message = "A calendar of someone else's is never deleted";
            return Err(BridgeError::refusal(message));
        }

        let auth = Auth::bearer(self.token);
        self.run(gcal_calendar_delete(IO, &auth, calendar))
            .map(drop)
    }

    /// Takes a calendar off the user's list, refused on one of their own,
    /// which nothing would show anymore.
    pub fn unlist_calendar(&mut self, calendar: &str) -> Result<(), BridgeError> {
        if !self.standing(calendar)?.rights().unlist {
            let message = "A calendar of the user's own stays on their list";
            return Err(BridgeError::refusal(message));
        }

        let auth = Auth::bearer(self.token);
        self.run(gcal_calendar_list_entry_delete(IO, &auth, calendar))
            .map(drop)
    }

    /// Lists the people and groups a calendar is shared with, as [`person`]
    /// reads each rule.
    pub fn list_people(&mut self, calendar: &str) -> Result<Vec<CalendarPerson>, BridgeError> {
        let standing = self.standing(calendar)?;
        let auth = Auth::bearer(self.token);
        let mut people = Vec::new();
        let mut page_token: Option<String> = None;

        loop {
            let params = GcalAclRuleListParams {
                page_token: page_token.as_deref(),
                ..Default::default()
            };
            let page = self.run(gcal_acl_rule_list(IO, &auth, calendar, &params))?;
            let rules = page.items.into_iter();
            people.extend(rules.filter_map(|rule| person(rule, &standing)));

            match page.next_page_token {
                Some(next) => page_token = Some(next),
                None => return Ok(people),
            }
        }
    }

    /// Shares a calendar with an address, which Google emails.
    ///
    /// Inserting a rule an address already has replaces it: one the calendar
    /// stands on ([`Standing::stands_on`]) is refused.
    pub fn share_calendar(
        &mut self,
        calendar: &str,
        address: &str,
        role: &str,
    ) -> Result<(), BridgeError> {
        let role = granted(role)?;
        if !address.contains('@') {
            let message = format!("{address} is no email address");
            return Err(BridgeError::refusal(message));
        }
        if self.standing(calendar)?.stands_on(address) {
            return Err(own_access());
        }

        let auth = Auth::bearer(self.token);
        let rule = GcalAclRule {
            scope: Some(GcalAclScope {
                scope_type: Some(GcalAclScopeType::User),
                value: Some(address.into()),
            }),
            role: Some(role),
            ..Default::default()
        };
        self.run(gcal_acl_rule_insert(IO, &auth, calendar, &rule, Some(true)))
            .map(drop)
    }

    /// Changes what a person may do, Google emailing them.
    pub fn change_role(
        &mut self,
        calendar: &str,
        rule: &str,
        role: &str,
    ) -> Result<(), BridgeError> {
        let role = granted(role)?;
        self.check_rule(calendar, rule)?;

        let auth = Auth::bearer(self.token);
        let patch = GcalAclRule {
            role: Some(role),
            ..Default::default()
        };
        let coroutine = gcal_acl_rule_patch(IO, &auth, calendar, rule, &patch, Some(true));
        self.run(coroutine).map(drop)
    }

    /// Takes a person's access away.
    pub fn unshare_calendar(&mut self, calendar: &str, rule: &str) -> Result<(), BridgeError> {
        self.check_rule(calendar, rule)?;

        let auth = Auth::bearer(self.token);
        self.run(gcal_acl_rule_delete(IO, &auth, calendar, rule))
            .map(drop)
    }

    /// Refuses a rule the app leaves as it is: the owner's, everyone's, a
    /// domain's, a group's, one with a role it does not grant.
    fn check_rule(&mut self, calendar: &str, rule: &str) -> Result<(), BridgeError> {
        let standing = self.standing(calendar)?;
        let auth = Auth::bearer(self.token);
        let rule = self.run(gcal_acl_rule_get(IO, &auth, calendar, rule))?;

        match person(rule, &standing) {
            Some(person) if !person.fixed => Ok(()),
            _ => Err(own_access()),
        }
    }

    /// Reads whose a calendar is: its entry on the user's list, and the
    /// account's address off the primary one.
    fn standing(&mut self, calendar: &str) -> Result<Standing, BridgeError> {
        let auth = Auth::bearer(self.token);
        let entry = self.run(gcal_calendar_list_entry_get(IO, &auth, calendar))?;
        let primary = match entry.primary {
            Some(true) => entry.id.clone(),
            _ => self.primary_id()?,
        };

        Ok(Standing { entry, primary })
    }
}

/// A calendar on the user's list, and the account's own address.
struct Standing {
    entry: GcalCalendarListEntry,
    primary: Option<String>,
}

impl Standing {
    fn owned(&self) -> bool {
        owned(&self.entry, self.primary.as_deref())
    }

    fn rights(&self) -> CalendarRights {
        rights(&self.entry, self.primary.as_deref())
    }

    /// Whether an address is one the calendar stands on: its own id, which
    /// Google lists as an owner, its data owner's and the user's.
    fn stands_on(&self, address: &str) -> bool {
        [&self.entry.id, &self.entry.data_owner, &self.primary]
            .into_iter()
            .flatten()
            .any(|own| own.eq_ignore_ascii_case(address))
    }
}

/// The refusal of a rule [`person`] leaves out or fixed.
fn own_access() -> BridgeError {
    BridgeError::refusal("This access is the calendar's own and stays as it is")
}

/// A rule as a person the calendar is shared with.
///
/// Left out: everyone's and a domain's, whose access is no person's, the
/// ones the calendar stands on ([`Standing::stands_on`]), and one granting
/// nothing. A group's, and a role the app does not grant, are fixed.
fn person(rule: GcalAclRule, standing: &Standing) -> Option<CalendarPerson> {
    let scope = rule.scope?;
    let group = match scope.scope_type {
        Some(GcalAclScopeType::User) => false,
        Some(GcalAclScopeType::Group) => true,
        _ => return None,
    };
    let address = scope.value.filter(|value| !value.is_empty())?;
    let role = rule.role.filter(|role| *role != GcalAccessRole::None)?;
    if standing.stands_on(&address) {
        return None;
    }

    let role = spelled(&role);
    Some(CalendarPerson {
        id: rule.id?,
        address,
        fixed: group || granted(&role).is_err(),
        role,
    })
}

/// A role the app grants, any other refused.
fn granted(role: &str) -> Result<GcalAccessRole, BridgeError> {
    match role {
        "freeBusyReader" => Ok(GcalAccessRole::FreeBusyReader),
        "reader" => Ok(GcalAccessRole::Reader),
        "writer" => Ok(GcalAccessRole::Writer),
        "owner" => Ok(GcalAccessRole::Owner),
        _ => Err(BridgeError::refusal(format!("No access named {role}"))),
    }
}

/// A role as Google spells it.
fn spelled(role: &GcalAccessRole) -> String {
    match role {
        GcalAccessRole::None => "none",
        GcalAccessRole::FreeBusyReader => "freeBusyReader",
        GcalAccessRole::Reader => "reader",
        GcalAccessRole::WriterWithoutPrivateAccess => "writerWithoutPrivateAccess",
        GcalAccessRole::Writer => "writer",
        GcalAccessRole::Owner => "owner",
        GcalAccessRole::Unknown(role) => role,
    }
    .into()
}

/// Whether a calendar is the user's: their primary one, or one whose data
/// owner is `primary`, the account's address. Unsaid, it is not.
fn owned(entry: &GcalCalendarListEntry, primary: Option<&str>) -> bool {
    let owner = entry.data_owner.as_deref();

    entry.primary == Some(true)
        || matches!((owner, primary), (Some(owner), Some(own)) if owner.eq_ignore_ascii_case(own))
}

/// What the user may do with a calendar of their list, `primary` the
/// account's address.
pub fn rights(entry: &GcalCalendarListEntry, primary: Option<&str>) -> CalendarRights {
    let owned = owned(entry, primary);
    let manages = entry.access_role == Some(GcalAccessRole::Owner);
    let named = entry.data_owner.as_ref().or(entry.id.as_ref());
    let person = |address: &&String| address.contains('@') && !address.ends_with(MINTED);

    CalendarRights {
        access: entry.access_role.as_ref().map(spelled).unwrap_or_default(),
        primary: entry.primary == Some(true),
        owned,
        owner: named.filter(person).filter(|_| !owned).cloned(),
        rename: true,
        recolor: true,
        delete: owned && manages && entry.primary != Some(true),
        unlist: !owned,
        share: manages,
    }
}

/// The black or white readable on a `#RRGGBB` color, [`None`] when it is
/// none.
fn foreground(color: &str) -> Option<&'static str> {
    let digits = color.strip_prefix('#').filter(|digits| digits.len() == 6)?;
    let rgb = u32::from_str_radix(digits, 16).ok()?;
    let (r, g, b) = (rgb >> 16, rgb >> 8 & 0xff, rgb & 0xff);
    let light = (r * 299 + g * 587 + b * 114) / 1000 >= 128;

    Some(if light { "#000000" } else { "#ffffff" })
}

#[cfg(test)]
mod tests;
