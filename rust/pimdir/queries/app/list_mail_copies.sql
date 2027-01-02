-- What a list groups its messages by thread from: every message of a set of
-- collections (the `collections` slot) under list_mail_page_filtered's
-- filters and floor, in its order, each where it is, with its day on the
-- wall clock :shift minutes east of UTC (count_mail_by_day's) and its marks,
-- and none of the text a page reads.
SELECT i.collection, i.link_id,
       date(nullif(i.sort_key, ''), coalesce(:shift, 0) || ' minutes') AS day,
       i.marks & 1 AS seen, (i.marks & 4) / 4 AS flagged,
       coalesce((SELECT s.attachment FROM summary s
                 WHERE s.item = i.id AND s.component = 'mail'), 0) AS attachment
FROM items i
WHERE i.collection IN (SELECT value FROM temp.param WHERE slot = 'collections') AND i.deleted = 0
  AND (:seen IS NULL
       OR :seen = (i.marks & 1))
  AND (:attachment IS NULL
       OR EXISTS (SELECT 1 FROM summary a
                  WHERE a.item = i.id AND a.attachment = :attachment))
  AND i.sort_key >= coalesce(:since, '')
ORDER BY i.sort_key DESC, i.seq DESC, i.collection DESC;
