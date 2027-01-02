-- Files an id under a conversation; one already filed stays where it is.
INSERT OR IGNORE INTO conversation(id, thread) VALUES(:id, :thread);
