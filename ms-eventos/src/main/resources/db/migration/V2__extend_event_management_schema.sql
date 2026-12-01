-- 1. Ampliación de events

ALTER TABLE events
    ADD COLUMN type VARCHAR(255) NOT NULL,
    ADD COLUMN category_id VARCHAR(50) NOT NULL,
    ALTER COLUMN description SET NOT NULL;

ALTER TABLE events
    ADD CONSTRAINT chk_events_name_not_blank
        CHECK (btrim(name) <> ''),
    ADD CONSTRAINT chk_events_description_not_blank
        CHECK (btrim(description) <> ''),
    ADD CONSTRAINT chk_events_location_not_blank
        CHECK (btrim(location) <> ''),
    ADD CONSTRAINT chk_events_type_not_blank
        CHECK (btrim(type) <> ''),
    ADD CONSTRAINT chk_events_category_id
        CHECK (category_id IN (
            'MUSICA',
            'DEPORTES',
            'TEATRO',
            'CONFERENCIAS',
            'OTROS'
        )),
    ADD CONSTRAINT chk_events_status
        CHECK (status IN (
            'BORRADOR',
            'PENDIENTE_PUBLICACION',
            'PUBLICADO',
            'ERROR_PUBLICACION',
            'FINALIZADO'
        ));


-- 2. Participantes

CREATE TABLE participants (
    id UUID PRIMARY KEY,
    name VARCHAR(255) NOT NULL,
    normalized_name VARCHAR(255) NOT NULL UNIQUE,

    CONSTRAINT chk_participants_name_not_blank
        CHECK (btrim(name) <> ''),

    CONSTRAINT chk_participants_normalized_name_not_blank
        CHECK (btrim(normalized_name) <> '')
);


-- 3. Asociación entre eventos y participantes

CREATE TABLE event_participants (
    event_id VARCHAR(255) NOT NULL,
    participant_id UUID NOT NULL,

    CONSTRAINT pk_event_participants
        PRIMARY KEY (event_id, participant_id),

    CONSTRAINT fk_event_participants_event
        FOREIGN KEY (event_id)
        REFERENCES events(event_id)
        ON DELETE CASCADE,

    CONSTRAINT fk_event_participants_participant
        FOREIGN KEY (participant_id)
        REFERENCES participants(id)
        ON DELETE CASCADE
);


-- 4. Zonas de eventos

CREATE TABLE event_zones (
    id UUID PRIMARY KEY,
    event_id VARCHAR(255) NOT NULL,
    zone_id VARCHAR(255) NOT NULL,
    ticket_type VARCHAR(10) NOT NULL,
    capacity INTEGER,
    price_ars NUMERIC(12,2) NOT NULL,

    CONSTRAINT fk_event_zones_event
        FOREIGN KEY (event_id)
        REFERENCES events(event_id)
        ON DELETE CASCADE,

    CONSTRAINT chk_event_zones_zone_id_not_blank
        CHECK (btrim(zone_id) <> ''),

    CONSTRAINT chk_event_zones_ticket_type
        CHECK (ticket_type IN ('NUMBERED', 'UNNUMBERED')),

    CONSTRAINT chk_event_zones_capacity
        CHECK (
            (ticket_type = 'NUMBERED' AND capacity IS NULL)
            OR
            (ticket_type = 'UNNUMBERED' AND capacity IS NOT NULL AND capacity > 0)
        ),

    CONSTRAINT chk_event_zones_price_positive
        CHECK (price_ars > 0)
);

CREATE INDEX idx_event_zones_event_id
    ON event_zones(event_id);


-- 5. Asientos de zonas numeradas

CREATE TABLE zone_seats (
    zone_id UUID NOT NULL,
    seat_number INTEGER NOT NULL,

    CONSTRAINT pk_zone_seats
        PRIMARY KEY (zone_id, seat_number),

    CONSTRAINT fk_zone_seats_event_zone
        FOREIGN KEY (zone_id)
        REFERENCES event_zones(id)
        ON DELETE CASCADE,

    CONSTRAINT chk_zone_seats_seat_number_positive
        CHECK (seat_number > 0)
);
