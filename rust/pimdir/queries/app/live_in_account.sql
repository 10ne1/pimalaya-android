-- Whether the phone shows a message live in a collection of an account other
-- than :collection and those the `hidden` slot names, a pending create
-- included: what a removal from :collection must not destroy.
SELECT 1 FROM items i
WHERE i.link_id = :link_id AND i.collection <> :collection
  AND substr(i.collection, 1, length(:account)) = :account
  AND i.collection NOT IN (SELECT value FROM temp.param WHERE slot = 'hidden')
  AND i.deleted = 0 AND i.retained_at IS NULL
LIMIT 1;
