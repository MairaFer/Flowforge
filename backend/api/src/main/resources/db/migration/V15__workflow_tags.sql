ALTER TABLE workflows ADD COLUMN tags jsonb NOT NULL DEFAULT '[]'::jsonb
    CHECK (jsonb_typeof(tags) = 'array' AND jsonb_array_length(tags) <= 10);
