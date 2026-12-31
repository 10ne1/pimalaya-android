-- PURGE_RETAINED_BEFORE for messages alone (:mail 1) or for every other kind
-- (:mail 0): a message deleted for good is kept by nothing, its server's trash
-- being what restores one, where a card or an event is kept until its owner
-- frees it. Seeks items_by_retained.
DELETE FROM items
WHERE retained_at IS NOT NULL AND retained_at < :before
  AND (SELECT c.kind = 'message/rfc822' FROM collections c
       WHERE c.id = items.collection) = :mail;
