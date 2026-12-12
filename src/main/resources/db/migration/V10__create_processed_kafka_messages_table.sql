CREATE TABLE processed_kafka_messages (
    message_id UUID PRIMARY KEY,

    delivery_id UUID NOT NULL,

    consumer_group VARCHAR(120) NOT NULL,

    topic VARCHAR(200) NOT NULL,

    partition_id INTEGER,

    offset_value BIGINT,

    processed_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_processed_kafka_messages_delivery_id
    ON processed_kafka_messages (delivery_id);

CREATE INDEX idx_processed_kafka_messages_processed_at
    ON processed_kafka_messages (processed_at);
