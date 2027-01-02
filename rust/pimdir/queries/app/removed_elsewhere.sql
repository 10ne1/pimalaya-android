-- The collections of an account other than :collection where this source binds
-- the server handle :handle, with a base, and a removal of it is staged, each
-- with its link id there: on a source listed account-wide, the other mailboxes
-- one message was deleted from.
SELECT b.collection, i.link_id FROM bindings b
JOIN items i ON i.id = b.item
WHERE b.collection IN (SELECT id FROM collections
                       WHERE substr(id, 1, length(:account)) = :account
                         AND id <> :collection)
  AND b.source = :source AND b.handle = :handle
  AND b.base_present = 1 AND substr(b.handle, 1, 1) <> char(1)
  AND i.deleted = 1 AND i.retained_at IS NULL;
