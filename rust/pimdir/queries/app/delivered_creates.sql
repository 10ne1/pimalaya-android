-- A collection's live creates this source took, based under their provisional
-- handles until a listing lands them (SYNC §2), each with its sort key, which
-- tells whether a listing down to a floor would name it. Read off the range of
-- provisional handles [:low, :high), so the cost follows the creates.
SELECT i.link_id, i.sort_key FROM bindings b
JOIN items i ON i.id = b.item
WHERE b.collection = :collection AND b.source = :source
  AND b.handle >= :low AND b.handle < :high
  AND b.base_present = 1 AND i.deleted = 0 AND i.retained_at IS NULL;
