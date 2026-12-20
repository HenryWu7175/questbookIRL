package irlquestbook.backend;

/** Keep irreversible provider operations separate from credential and session handling. */
@org.springframework.stereotype.Component
class ProviderAccounts {
    /** Delete the provider identity only after matching both the account session and fresh TOTP. */
    void delete(String token, String apiKey) {
        try {
            var request =
                    java.net.http.HttpRequest.newBuilder(
                                    java.net.URI.create(
                                            "https://identitytoolkit.googleapis.com/v1/accounts:delete?key="
                                                    + apiKey))
                            .timeout(java.time.Duration.ofSeconds(12))
                            .header("Content-Type", "application/json")
                            .POST(
                                    java.net.http.HttpRequest.BodyPublishers.ofString(
                                            "{\"idToken\":\"" + token + "\"}"))
                            .build();
            try (var client = java.net.http.HttpClient.newHttpClient()) {
                if (client.send(request, java.net.http.HttpResponse.BodyHandlers.discarding())
                                .statusCode()
                        != 200) throw new IllegalStateException("Provider declined deletion");
            }
        } catch (java.io.IOException | InterruptedException failure) {
            throw new IllegalStateException("Provider unavailable");
        }
    }
}
