const API_BASE_URL =
    import.meta.env.VITE_API_BASE_URL ||
    "http://localhost:8080/api";

export async function getJson(path, signal) {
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
            "Cannot connect to the backend. Check that Spring Boot is running.",
        );
    }

    if (!response.ok) {
        const problem = await response.json().catch(() => null);

        throw new Error(
            problem?.detail || `The request failed (${response.status}).`,
        );
    }

    try {
        return await response.json();
    } catch (error) {
        if (error.name === "AbortError") {
            throw error;
        }

        throw new Error("The backend returned an unexpected response.");
    }
}

async function getArray(path, signal) {
    const data = await getJson(path, signal);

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
