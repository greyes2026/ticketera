package com.ticketera.eventos.domain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ParticipantTest {

    @Test
    void collapsesVisibleNameWhitespaceAndPreservesCasingAndNormalizedKey() {
        Participant participant = new Participant("  The   ARTIST\tName  ");

        assertEquals("The ARTIST Name", participant.getName());
        assertEquals("the artist name", participant.getNormalizedName());
    }
}
