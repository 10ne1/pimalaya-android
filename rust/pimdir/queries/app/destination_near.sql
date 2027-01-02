-- io-pimdir's destination_for_link, a collection of the same account before any
-- other: where this source holds a pending create of the identity in another
-- collection, a delivered one included. Two accounts may hold one message, each
-- moving it on its own.
SELECT b.collection, b.handle FROM items i JOIN bindings b ON b.item = i.id
WHERE (i.link_id = :link_id OR i.link_id = 'dup:' || :link_id || '#' || char(1) || :link_id)
  AND b.source = :source AND b.collection != :collection
  AND (b.base_present = 0 OR substr(b.handle, 1, 1) = char(1))
ORDER BY substr(b.collection, 1, length(:account)) = :account DESC,
         i.link_id != :link_id, b.collection LIMIT 1;
