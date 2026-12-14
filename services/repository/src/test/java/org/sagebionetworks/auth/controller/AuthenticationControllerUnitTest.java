package org.sagebionetworks.auth.controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.sagebionetworks.repo.model.auth.AccessTokenGenerationRequest;
import org.sagebionetworks.repo.model.auth.AccessTokenGenerationResponse;
import org.sagebionetworks.repo.model.oauth.OAuthScope;
import org.sagebionetworks.repo.web.RequiredScope;
import org.sagebionetworks.repo.service.auth.AuthenticationService;
import org.springframework.web.util.UriComponentsBuilder;

@ExtendWith(MockitoExtension.class)
public class AuthenticationControllerUnitTest {

	@Mock
	private AuthenticationService mockAuthenticationService;

	@InjectMocks
	private AuthenticationController controller;

	@Test
	public void testCreateReadOnlyAccessTokenPassesTheBearerTokenFromTheSynapseAuthorizationHeader() {
		AccessTokenGenerationResponse expected = new AccessTokenGenerationResponse().setToken("newToken");
		when(mockAuthenticationService.createReadOnlyAccessToken(1L, "callerToken", 2L, "https://host/auth/v1")).thenReturn(expected);

		// method under test
		AccessTokenGenerationResponse response = controller.createReadOnlyAccessToken(1L, "Bearer callerToken", 2L,
				UriComponentsBuilder.fromUriString("https://host"));

		assertEquals(expected, response);
		verify(mockAuthenticationService).createReadOnlyAccessToken(1L, "callerToken", 2L, "https://host/auth/v1");
	}

	@Test
	public void testCreateReadOnlyAccessTokenWithoutTheHeaderPassesANullToken() {
		// the service rejects a null token, so a missing header cannot bypass the OAuth client check
		controller.createReadOnlyAccessToken(1L, null, 2L, UriComponentsBuilder.fromUriString("https://host"));

		verify(mockAuthenticationService).createReadOnlyAccessToken(1L, null, 2L, "https://host/auth/v1");
	}

	@Test
	public void testCreateReadOnlyAccessTokenWithANonBearerHeaderPassesANullToken() {
		controller.createReadOnlyAccessToken(1L, "Basic abc", 2L, UriComponentsBuilder.fromUriString("https://host"));

		verify(mockAuthenticationService).createReadOnlyAccessToken(1L, null, 2L, "https://host/auth/v1");
	}

	/*
	 * A read-only impersonation token only has the view and download scopes (see OIDCTokenManagerImplTest). It must not be able
	 * to create a personal access token, since a PAT outlives the impersonation token and is not marked as impersonation.
	 */
	@Test
	public void testCreatePersonalAccessTokenRequiresAScopeTheReadOnlyImpersonationTokenLacks() throws Exception {
		RequiredScope annotation = AuthenticationController.class.getMethod("createPersonalAccessToken", Long.class, String.class,
				AccessTokenGenerationRequest.class, UriComponentsBuilder.class).getAnnotation(RequiredScope.class);
		assertNotNull(annotation);
		Set<OAuthScope> required = new HashSet<>(Arrays.asList(annotation.value()));
		Set<OAuthScope> readOnlyTokenScopes = new HashSet<>(Arrays.asList(OAuthScope.view, OAuthScope.download));

		assertEquals(new HashSet<>(Arrays.asList(OAuthScope.authorize)), required);
		assertFalse(readOnlyTokenScopes.containsAll(required));
	}

	@Test
	public void testCreateReadOnlyAccessTokenRequiresAScopeTheReadOnlyImpersonationTokenLacks() throws Exception {
		RequiredScope annotation = AuthenticationController.class.getMethod("createReadOnlyAccessToken", Long.class, String.class,
				Long.class, UriComponentsBuilder.class).getAnnotation(RequiredScope.class);
		assertNotNull(annotation);
		Set<OAuthScope> required = new HashSet<>(Arrays.asList(annotation.value()));
		Set<OAuthScope> readOnlyTokenScopes = new HashSet<>(Arrays.asList(OAuthScope.view, OAuthScope.download));

		// a read-only token cannot be used to create another one
		assertEquals(new HashSet<>(Arrays.asList(OAuthScope.authorize, OAuthScope.view, OAuthScope.download)), required);
		assertFalse(readOnlyTokenScopes.containsAll(required));
	}
}
