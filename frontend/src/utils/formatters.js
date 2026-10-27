/*
UTC formatting prevents the displayed month from shifting because of
the browser’s timezone.
 */

const numberFormatter = new Intl.NumberFormat("en-US", {
    minimumFractionDigits: 2,
    maximumFractionDigits: 2,
});

const monthFormatter = new Intl.DateTimeFormat("en-US", {
    month: "short",
    year: "numeric",
    timeZone: "UTC",
});

export function formatNumber(value) {
    if (value === null || value === undefined) {
        return "N/A";
    }

    const number = Number(value);

    return Number.isFinite(number)
        ? numberFormatter.format(number)
        : "N/A";
}

export function formatPercentage(value) {
    if (value === null || value === undefined) {
        return "N/A";
    }

    return `${formatNumber(value)}%`;
}

export function formatMonth(value) {
    const [year, month] = value.slice(0, 7).split("-").map(Number);

    return monthFormatter.format(
        new Date(Date.UTC(year, month - 1, 1)),
    );
}