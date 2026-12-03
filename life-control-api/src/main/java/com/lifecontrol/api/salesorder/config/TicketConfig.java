package com.lifecontrol.api.salesorder.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Enables binding of {@link TicketProperties}.
 *
 * <p>Mirrors {@code config.fiscal.FiscalConfig}: a {@code @Configuration} class placed beside its properties
 * record, registering it with {@code @EnableConfigurationProperties}. The repository registers every properties
 * record this way rather than through component scanning, so a record that stops being registered is a missing
 * binding at startup instead of a bean that silently is not there.</p>
 *
 * <p><b>Why it sits under {@code salesorder} and not under {@code config.ticket}.</b> The convention places
 * properties records in {@code com.lifecontrol.api.config.<module>}; this one lives beside its only consumer
 * because {@code T8} owns the sales-order module and no other slice reads the value. Moving it to {@code config}
 * once a second consumer exists is a rename and nothing else, and naming the deviation here is cheaper than a
 * reader wondering which of the two layouts is the convention.</p>
 *
 * <p>There is no bean beyond the record: unlike {@code FiscalConfig}, nothing has to be derived at startup — a
 * blank base URL is a legal deployment and the record answers that question itself.</p>
 */
@Configuration
@EnableConfigurationProperties(TicketProperties.class)
public class TicketConfig {}
