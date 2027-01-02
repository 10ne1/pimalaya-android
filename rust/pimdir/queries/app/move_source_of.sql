-- The staged move a pending create targets: a bound tombstone, not retained,
-- of its identity (:link_id, or :key a minted key was minted over, NULL for
-- none) in another collection of the account, its collection and handle. Two
-- accounts may hold one message, and no move goes from one to the other.
SELECT i.collection, b.handle FROM items i
JOIN bindings b ON b.item = i.id
               AND b.source = :source
WHERE i.link_id IN (:link_id, :key) AND i.collection <> :collection
  AND i.deleted = 1 AND i.retained_at IS NULL AND b.base_present = 1
  AND substr(i.collection, 1, length(:account)) = :account
ORDER BY i.id LIMIT 1;
