package com.thida.foodpriceforecasting;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

@SpringBootTest
class FoodPriceForecastingApplicationTests extends IsolatedH2TestSupport{
	@Autowired
	private DataSource dataSource;

	@Test
	void contextLoadsUsingIsolatedH2Database() throws Exception {
		try (var connection = dataSource.getConnection()) {
			assertEquals("H2", connection.getMetaData().getDatabaseProductName());
			assertTrue(connection.getMetaData().getURL().startsWith("jdbc:h2:mem:"));
		}
	}

}
