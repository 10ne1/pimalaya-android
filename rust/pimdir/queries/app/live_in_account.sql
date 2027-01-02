-- Whether the phone shows the message :handle names live in a collection of an
-- account other than :collection and those the `hidden` slot names: what a
-- removal from :collection must not destroy. Bound there, it is known by the
-- handle, as two messages may share a Message-ID; a create no listing landed
-- has none, and is known by :link_id.
SELECT 1 FROM bindings b
JOIN items i ON i.id = b.item
WHERE b.collection IN (SELECT id FROM collections
                       WHERE substr(id, 1, length(:account)) = :account
                         AND id <> :collection
                         AND id NOT IN (SELECT value FROM temp.param WHERE slot = 'hidden'))
  AND b.source = :source AND b.handle = :handle
  AND i.deleted = 0 AND i.retained_at IS NULL
UNION ALL
SELECT 1 FROM items i
WHERE i.link_id = :link_id AND i.collection <> :collection
  AND substr(i.collection, 1, length(:account)) = :account
  AND i.collection NOT IN (SELECT value FROM temp.param WHERE slot = 'hidden')
  AND i.deleted = 0 AND i.retained_at IS NULL
  AND NOT EXISTS (SELECT 1 FROM bindings b
                  WHERE b.item = i.id AND b.source = :source
                    AND substr(b.handle, 1, 1) <> char(1))
LIMIT 1;
