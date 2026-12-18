package com.openloom.core.startup;

import com.openloom.core.domain.api.SysApiClientEntity;
import com.openloom.core.domain.menu.SysMenuEntity;
import com.openloom.core.service.seed.ISeedImportService;
import com.openloom.core.service.seed.SeedImportSupport;
import org.junit.jupiter.api.Test;

import java.util.Collection;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class SeedImportSupportTest {

    private static ISeedImportService service(Set<Class<?>> types) {
        return new ISeedImportService() {
            @Override
            public Set<Class<?>> seedEntityTypes() {
                return types;
            }

            @Override
            public int importSeed(Class<?> entityType, Collection<?> rows) {
                return 0;
            }
        };
    }

    @Test
    void index_maps_entity_to_service() {
        var menuService = service(Set.of(SysMenuEntity.class));
        var clientService = service(Set.of(SysApiClientEntity.class));
        var index = SeedImportSupport.index(List.of(menuService, clientService));
        assertEquals(menuService, index.get(SysMenuEntity.class));
        assertEquals(clientService, index.get(SysApiClientEntity.class));
        assertSame(menuService, SeedImportSupport.require(index, SysMenuEntity.class));
    }

    @Test
    void index_rejects_duplicate_claim() {
        var first = service(Set.of(SysMenuEntity.class));
        var second = service(Set.of(SysMenuEntity.class));
        var ex = assertThrows(IllegalStateException.class, () -> SeedImportSupport.index(List.of(first, second)));
        assertTrue(ex.getMessage().contains("重复认领"));
    }

    @Test
    void require_reports_missing_service() {
        var index = SeedImportSupport.index(List.of());
        var ex = assertThrows(IllegalStateException.class,
                () -> SeedImportSupport.require(index, SysMenuEntity.class));
        assertTrue(ex.getMessage().contains("ISeedImportService"));
    }

    @Test
    void checkEntityType_rejects_unowned_entity() {
        var menuService = service(Set.of(SysMenuEntity.class));
        assertThrows(IllegalArgumentException.class,
                () -> SeedImportSupport.checkEntityType(menuService, SysApiClientEntity.class));
        assertDoesNotThrow(() -> SeedImportSupport.checkEntityType(menuService, SysMenuEntity.class));
    }
}
