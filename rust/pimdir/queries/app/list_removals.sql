-- The removals staged in a collection that this source still binds, each with
-- the handle it is bound under and whether the source refused it (SYNC §5).
-- Seeks items_deleted.
SELECT i.link_id, b.handle, b.refusal IS NOT NULL FROM items i
JOIN bindings b ON b.item = i.id AND b.source = :source
WHERE i.collection = :collection AND i.deleted = 1 AND i.retained_at IS NULL
ORDER BY i.seq;
