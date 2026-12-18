package com.lifecontrol.api.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.lifecontrol.api.company.model.CompanyCountry;
import com.lifecontrol.api.company.model.CompanyRegion;
import com.lifecontrol.api.company.model.CompanyZone;
import com.lifecontrol.api.company.repository.CompanyCountryRepository;
import com.lifecontrol.api.company.repository.CompanyRegionRepository;
import com.lifecontrol.api.company.repository.CompanyRepository;
import com.lifecontrol.api.company.repository.CompanyZoneRepository;
import com.lifecontrol.api.country.repository.CountryRepository;
import com.lifecontrol.api.inventory.repository.StoreInventorySettingsRepository;
import com.lifecontrol.api.store.model.CompanyStore;
import com.lifecontrol.api.store.repository.CompanyStoreRepository;
import com.lifecontrol.api.store.repository.StoreAreaRepository;
import com.lifecontrol.api.store.repository.StoreLocationRepository;
import com.lifecontrol.api.store.repository.StoreZoneRepository;
import com.lifecontrol.api.support.AbstractPostgresIntegrationTest;
import com.lifecontrol.api.support.TenantFixtures;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.ObjectMapper;

/**
 * HTTP-level verification of the store's own fiscal postal code (ADR-0009, issue #1114).
 *
 * <p>Three behaviours are pinned here: a store created with {@code fiscalZipCode} stores and answers it; a
 * store created without it answers {@code null} — the column is nullable and every existing call site keeps
 * working; a zip that is not five digits is a 400 that names the field and stores nothing. And on the partial
 * update path: a PUT that states the zip writes it, a PUT that omits it leaves the stored zip where it was.</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@DisplayName("Company store fiscal zip code Integration Tests")
class CompanyStoreFiscalZipCodeIntegrationTest extends AbstractPostgresIntegrationTest {

    private static final SimpleGrantedAuthority ROLE_LC_ADMIN = new SimpleGrantedAuthority("ROLE_lc-admin");

    private static final String BASE_URL =
            "/api/companies/{companyId}/countries/{companyCountryId}/regions/{regionId}/zones/{zoneId}/stores";
    private static final String STORE_URL = BASE_URL + "/{storeId}";

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private CompanyRepository companyRepository;

    @Autowired
    private CountryRepository countryRepository;

    @Autowired
    private CompanyCountryRepository companyCountryRepository;

    @Autowired
    private CompanyRegionRepository companyRegionRepository;

    @Autowired
    private CompanyZoneRepository companyZoneRepository;

    @Autowired
    private CompanyStoreRepository companyStoreRepository;

    @Autowired
    private StoreAreaRepository storeAreaRepository;

    @Autowired
    private StoreZoneRepository storeZoneRepository;

    @Autowired
    private StoreLocationRepository storeLocationRepository;

    @Autowired
    private StoreInventorySettingsRepository storeInventorySettingsRepository;

    private UUID companyId;
    private UUID companyCountryId;
    private UUID regionId;
    private UUID zoneId;
    private UUID storeId;

    /** The stores this class created through the endpoint, so their chain does not outlive it. */
    private final List<UUID> storesCreatedThroughTheEndpoint = new ArrayList<>();

    @BeforeEach
    void setUp() {
        seedCompanyHierarchy();
    }

    @AfterEach
    void removeStoresCreatedThroughTheEndpoint() {
        for (var createdStoreId : List.copyOf(storesCreatedThroughTheEndpoint)) {
            storeInventorySettingsRepository
                    .findById(createdStoreId)
                    .ifPresent(storeInventorySettingsRepository::delete);
            TenantFixtures.inTenant(companyId, () -> {
                storeAreaRepository
                        .findByCompanyStoreIdOrderByDisplayOrderAscAreaCodeAsc(createdStoreId)
                        .forEach(area -> {
                            storeZoneRepository
                                    .findByStoreAreaIdOrderByDisplayOrderAscZoneCodeAsc(area.getId())
                                    .forEach(zone -> {
                                        storeLocationRepository.deleteAll(
                                                storeLocationRepository
                                                        .findByStoreZoneIdOrderByDisplayOrderAscLocationCodeAsc(
                                                                zone.getId()));
                                        storeZoneRepository.deleteById(zone.getId());
                                    });
                            storeAreaRepository.deleteById(area.getId());
                        });
                companyStoreRepository.findById(createdStoreId).ifPresent(companyStoreRepository::delete);
            });
        }
        storesCreatedThroughTheEndpoint.clear();
    }

    private void seedCompanyHierarchy() {
        var country = countryRepository.findByCountryCode("MX").orElseThrow();

        var company = TenantFixtures.findOrCreate(
                companyRepository, "STORE-FISCAL-ZIP-KEY", "Store Fiscal Zip Test Company", "SFZP010101ABC");

        companyId = company.getId();
        TenantFixtures.inTenant(companyId, () -> {
            var companyCountry = companyCountryRepository
                    .findByCompanyIdAndCountryId(company.getId(), country.getId())
                    .orElseGet(() -> companyCountryRepository.save(CompanyCountry.builder()
                            .company(company)
                            .country(country)
                            .build()));

            var region =
                    companyRegionRepository.findByCompanyCountryIdOrderByRegionNameAsc(companyCountry.getId()).stream()
                            .findFirst()
                            .orElseGet(() -> companyRegionRepository.save(CompanyRegion.builder()
                                    .companyCountry(companyCountry)
                                    .regionCode("SFZ")
                                    .regionName("Store Fiscal Zip Region")
                                    .enabled(true)
                                    .build()));

            var zone = companyZoneRepository.findByCompanyRegionIdOrderByZoneNameAsc(region.getId()).stream()
                    .findFirst()
                    .orElseGet(() -> companyZoneRepository.save(CompanyZone.builder()
                            .companyRegion(region)
                            .zoneCode("SFZ")
                            .zoneName("Store Fiscal Zip Zone")
                            .enabled(true)
                            .build()));

            var store = companyStoreRepository.findByCompanyZoneId(zone.getId()).stream()
                    .findFirst()
                    .orElseGet(() -> companyStoreRepository.save(CompanyStore.builder()
                            .companyZone(zone)
                            .storeName("Fiscal Zip Baseline Store")
                            .enabled(true)
                            .build()));

            companyId = company.getId();
            companyCountryId = companyCountry.getId();
            regionId = region.getId();
            zoneId = zone.getId();
            storeId = store.getId();
        });
    }

    private UUID createStore(String json) throws Exception {
        var body = mockMvc.perform(post(BASE_URL, companyId, companyCountryId, regionId, zoneId)
                        .with(jwt().authorities(ROLE_LC_ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json))
                .andExpect(status().isCreated())
                .andReturn()
                .getResponse()
                .getContentAsString();
        var created = UUID.fromString(objectMapper.readTree(body).get("id").asText());
        storesCreatedThroughTheEndpoint.add(created);
        return created;
    }

    private String storedZipOf(UUID id) {
        return TenantFixtures.inTenant(
                        companyId, () -> companyStoreRepository.findById(id).orElseThrow())
                .getFiscalZipCode();
    }

    @Test
    @DisplayName("creating a store with a fiscal zip stores it and answers it")
    void createWithFiscalZipStoresAndAnswersIt() throws Exception {
        var body = mockMvc.perform(post(BASE_URL, companyId, companyCountryId, regionId, zoneId)
                        .with(jwt().authorities(ROLE_LC_ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Frontier Store A\",\"fiscalZipCode\":\"22000\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.fiscalZipCode").value("22000"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        var created = UUID.fromString(objectMapper.readTree(body).get("id").asText());
        storesCreatedThroughTheEndpoint.add(created);
        assertThat(storedZipOf(created)).isEqualTo("22000");
    }

    @Test
    @DisplayName("a store created without a fiscal zip answers null, which is today's store")
    void createWithoutFiscalZipAnswersNull() throws Exception {
        var created = createStore("{\"storeName\":\"Plain Store B\"}");

        assertThat(storedZipOf(created)).isNull();
        mockMvc.perform(put(STORE_URL, companyId, companyCountryId, regionId, zoneId, storeId)
                        .with(jwt().authorities(ROLE_LC_ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"plain@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fiscalZipCode").value(nullValue()));
    }

    @Test
    @DisplayName("a four-digit fiscal zip is a 400 that names the field, and stores nothing")
    void malformedFiscalZipIsRefusedAndStoresNothing() throws Exception {
        mockMvc.perform(post(BASE_URL, companyId, companyCountryId, regionId, zoneId)
                        .with(jwt().authorities(ROLE_LC_ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"storeName\":\"Bad Zip Store\",\"fiscalZipCode\":\"2200\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors.fiscalZipCode").value(containsString("five digits")));

        assertThat(TenantFixtures.inTenant(
                        companyId,
                        () -> companyStoreRepository.findByCompanyZoneId(zoneId).stream()
                                .filter(store -> "Bad Zip Store".equals(store.getStoreName()))
                                .count()))
                .as("nothing was stored: the shape is refused at the boundary")
                .isZero();
    }

    @Test
    @DisplayName("a PUT that states the zip writes it, and a PUT that omits it leaves it where it was")
    void updateStatesOrLeavesTheFiscalZip() throws Exception {
        // Its own store, not the shared baseline: the case mutates what it writes, so the seeded
        // row must stay untouched for the cases that assert today's null.
        var target = createStore("{\"storeName\":\"Update Fiscal Zip Store\"}");

        mockMvc.perform(put(STORE_URL, companyId, companyCountryId, regionId, zoneId, target)
                        .with(jwt().authorities(ROLE_LC_ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"fiscalZipCode\":\"22000\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fiscalZipCode").value("22000"));
        assertThat(storedZipOf(target)).isEqualTo("22000");

        mockMvc.perform(put(STORE_URL, companyId, companyCountryId, regionId, zoneId, target)
                        .with(jwt().authorities(ROLE_LC_ADMIN))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"later@example.com\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.fiscalZipCode").value("22000"));
        assertThat(storedZipOf(target)).isEqualTo("22000");
    }
}
