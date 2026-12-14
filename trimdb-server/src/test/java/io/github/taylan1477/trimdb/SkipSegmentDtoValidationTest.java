package io.github.taylan1477.trimdb;

import io.github.taylan1477.trimdb.dto.EpisodeTrimDto;
import io.github.taylan1477.trimdb.dto.SkipSegmentDto;
import io.github.taylan1477.trimdb.entity.EpisodeTrimEntity;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SkipSegmentDtoValidationTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();
    private final ObjectMapper mapper = new ObjectMapper();

    @Test
    void validSkipSegmentsPassValidationAndRoundTripThroughEntity() {
        SkipSegmentDto op = new SkipSegmentDto();
        op.setStart(90.0);
        op.setEnd(180.0);
        op.setType("OP");

        SkipSegmentDto ed = new SkipSegmentDto();
        ed.setStart(1300.0);
        ed.setEnd(1390.0);
        ed.setType("ED");

        EpisodeTrimDto dto = new EpisodeTrimDto();
        dto.setEpisode(1);
        dto.setDuration(1440.0);
        dto.setSkipSegments(List.of(op, ed));

        Set<ConstraintViolation<EpisodeTrimDto>> violations = validator.validate(dto);
        assertTrue(violations.isEmpty(), "Expected no validation errors for valid skip segments");

        EpisodeTrimEntity entity = new EpisodeTrimEntity();
        entity.setEpisode(1);
        entity.setDuration(1440.0);
        entity.setSkipSegmentsJson(mapper.writeValueAsString(dto.getSkipSegments()));

        List<SkipSegmentDto> decoded = entity.getSkipSegments();
        assertNotNull(decoded);
        assertEquals(2, decoded.size());
        assertEquals("OP", decoded.get(0).getType());
        assertEquals(90.0, decoded.get(0).getStart(), 0.01);
        assertEquals("ED", decoded.get(1).getType());
    }

    @Test
    void invalidRangeOrTypeFailsBeanValidation() {
        SkipSegmentDto badRange = new SkipSegmentDto();
        badRange.setStart(200.0);
        badRange.setEnd(150.0);
        badRange.setType("OP");
        assertFalse(validator.validate(badRange).isEmpty());

        SkipSegmentDto badType = new SkipSegmentDto();
        badType.setStart(10.0);
        badType.setEnd(50.0);
        badType.setType("INVALID_TYPE");
        assertFalse(validator.validate(badType).isEmpty());
    }
}
