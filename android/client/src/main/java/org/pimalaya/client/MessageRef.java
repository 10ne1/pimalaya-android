package org.pimalaya.client;

/**
 * One message a write addresses on the server.
 *
 * @param mailbox the mailbox holding it, by name
 * @param id its id on its backend (an IMAP UID, a provider id)
 * @param listed the checkpoint the id was listed under, null when unknown: an
 *     IMAP mailbox renumbered since gives the UID to another message, so the
 *     write is refused and stays staged
 */
public record MessageRef(String mailbox, String id, String listed) {}
