-- What the store's summaries say a live message names before it: its
-- References ids, then its In-Reply-To ids, each in document order, of one
-- copy of it (they are one message's).
SELECT r.role, r.value FROM store.summary_value r
WHERE r.item = (SELECT i.id FROM store.items i
                JOIN store.summary_value v ON v.item = i.id
                 AND v.role IN ('references', 'in-reply-to')
                WHERE i.link_id = :link_id AND i.deleted = 0
                ORDER BY v.role DESC, i.id LIMIT 1)
  AND r.role IN ('references', 'in-reply-to')
ORDER BY r.role DESC, r.position;
