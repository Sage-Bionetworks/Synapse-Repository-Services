package org.sagebionetworks.repo.manager.config;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

public class WebsocketApiTest {

	@Test
	public void testGetHttpUrlWithApiGatewayEndpoint() {
		WebsocketApi api = new WebsocketApi().setApiId("abcde")
				.setApiEndpoint("wss://abcde.execute-api.us-east-1.amazonaws.com").setStageName("prod");

		// call under test
		assertEquals("https://abcde.execute-api.us-east-1.amazonaws.com/prod/", api.getHttpUrl());
	}
}
