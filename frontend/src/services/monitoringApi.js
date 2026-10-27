const API_BASE_URL = "http://localhost:8080/api";

async function getArray(path, signal) {
    let response;

    try {
        response = await fetch(`${API_BASE_URL}${path}`, {
            signal,
            headers: {
                Accept: "application/json",
            },
        });
    } catch (error) {
        if (error.name === "AbortError") {
            throw error;
        }

        throw new Error(
            "Cannot connect to the backend. Check that Spring Boot is running on http://localhost:8080.",
        );
    }

    if (!response.ok) {
        const problem = await response.json().catch(() => null);

        throw new Error(
            problem?.detail || `The request failed (${response.status}).`,
        );
    }

    const data = await response.json();

    if (!Array.isArray(data)) {
        throw new Error("The backend returned an unexpected response.");
    }

    return data;
}

export function getRegions(signal) {
    return getArray("/regions", signal);
}

export function getFoods(signal) {
    return getArray("/foods", signal);
}

export function getMonitoring(regionId, foodId, signal) {
    const params = new URLSearchParams({
        regionId: String(regionId),
        foodId: String(foodId),
    });

    return getArray(`/monitoring?${params.toString()}`, signal);
}
