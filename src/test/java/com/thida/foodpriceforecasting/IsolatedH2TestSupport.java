package com.thida.foodpriceforecasting;

import com.thida.foodpriceforecasting.external.ExternalCollectionScheduler;
import com.thida.foodpriceforecasting.service.ForecastService;
import com.thida.foodpriceforecasting.service.MonitoringDataInitializer;
import com.thida.foodpriceforecasting.service.WfpDataScheduler;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import javax.sql.DataSource;
import java.util.UUID;

@Import(IsolatedH2TestSupport.H2DataSourceConfiguration.class)
@MockitoBean(types = {
        MonitoringDataInitializer.class,
        WfpDataScheduler.class,
        ExternalCollectionScheduler.class,
        ForecastService.class
})
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class IsolatedH2TestSupport {

    private static final String H2_URL =
            "jdbc:h2:mem:monitoring_"
                    + UUID.randomUUID().toString().replace("-", "")
                    + ";MODE=PostgreSQL;DB_CLOSE_DELAY=-1";

    @DynamicPropertySource
    static void isolateTestConfiguration(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> H2_URL);
        registry.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        registry.add("spring.datasource.username", () -> "sa");
        registry.add("spring.datasource.password", () -> "");

        registry.add(
                "spring.jpa.database-platform",
                () -> "org.hibernate.dialect.H2Dialect"
        );
        registry.add(
                "spring.jpa.properties.hibernate.dialect",
                () -> "org.hibernate.dialect.H2Dialect"
        );
        registry.add(
                "spring.jpa.properties.hibernate.default_schema",
                () -> "PUBLIC"
        );
        registry.add("spring.jpa.hibernate.ddl-auto", () -> "create-drop");
        registry.add("spring.sql.init.mode", () -> "never");

        registry.add(
                "spring.jpa.properties.hibernate.hbm2ddl.schema_filter_provider",
                () -> MonitoringH2SchemaFilterProvider.class.getName()
        );

        // Fail startup if another schema-generation statement fails.
        registry.add(
                "spring.jpa.properties.hibernate.hbm2ddl.halt_on_error",
                () -> "true"
        );

        registry.add("monitoring.import.enabled", () -> "false");
        registry.add("wfp.enabled", () -> "false");
        registry.add("external.acled.enabled", () -> "false");
        registry.add("external.chirps.enabled", () -> "false");
        registry.add("external.rtfx.enabled", () -> "false");
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class H2DataSourceConfiguration {

        @Bean(name = "dataSource")
        @Primary
        public DataSource dataSource() {
            var dataSource = new DriverManagerDataSource();
            dataSource.setDriverClassName("org.h2.Driver");
            dataSource.setUrl(H2_URL);
            dataSource.setUsername("sa");
            dataSource.setPassword("");
            return dataSource;
        }
    }
}