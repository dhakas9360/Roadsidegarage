package com.example.Garage.Dto;

import org.springframework.http.ResponseEntity;

import java.util.List;

/**
 * One page of a long list, newest first. The response body stays a plain JSON array; the X-Has-More
 * header says whether there is more. The client asks for the next page with ?before=<last id it has>.
 * Unlike page numbers, that neither skips nor repeats rows when new ones arrive in between, and page 500
 * is as fast as page 1.
 */
public record PageOf<T>(List<T> items, boolean hasMore) {

    public static final String HAS_MORE = "X-Has-More";
    public static final int MAX_SIZE = 200;

    /** The page size to use: what was asked for, within 1..MAX_SIZE. */
    public static int size(Integer requested, int defaultSize) {
        return requested == null ? defaultSize : Math.max(1, Math.min(MAX_SIZE, requested));
    }

    /** "Before" for the first page: every id is smaller. */
    public static long cursor(Long before) {
        return before == null ? Long.MAX_VALUE : before;
    }

    /** From rows fetched with one extra: the extra row only tells us that there is a next page. */
    public static <T> PageOf<T> of(List<T> rowsPlusOne, int size) {
        boolean more = rowsPlusOne.size() > size;
        return new PageOf<>(more ? List.copyOf(rowsPlusOne.subList(0, size)) : rowsPlusOne, more);
    }

    public ResponseEntity<List<T>> toResponse() {
        return ResponseEntity.ok().header(HAS_MORE, String.valueOf(hasMore)).body(items);
    }
}
