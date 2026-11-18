SELECT CONVERT(nvarchar(50), d.DOC_ID) AS external_id,
       d.ITEM AS marc_record,
       r.TITLE AS fallback_title
FROM dbo.DOC AS d
LEFT JOIN dbo.DOCREF AS r ON r.DOC_ID = d.DOC_ID
