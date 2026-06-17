package org.yun.service.academic;

import org.junit.jupiter.api.Test;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.yun.service.AcademicSearchService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ArxivAcademicSearchProviderTest {

    @Test
    void isSpringComponentWithFirstProviderOrder() {
        assertNotNull(ArxivAcademicSearchProvider.class.getAnnotation(Component.class));
        assertEquals(0, ArxivAcademicSearchProvider.class.getAnnotation(Order.class).value());
    }

    @Test
    void delegatesToAcademicSearchServiceArxivSearch() {
        AcademicSearchService service = mock(AcademicSearchService.class);
        when(service.searchArxiv("livestock", 8)).thenReturn(List.of());
        ArxivAcademicSearchProvider provider = new ArxivAcademicSearchProvider(service);

        assertEquals(List.of(), provider.search("livestock", 8));

        verify(service).searchArxiv("livestock", 8);
    }
}
