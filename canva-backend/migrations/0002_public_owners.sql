CREATE INDEX records_owner ON records(json_extract(value,'$.owner'))
WHERE json_extract(value,'$.owner') IS NOT NULL;
