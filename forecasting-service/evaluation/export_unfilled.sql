WITH selection AS (
    SELECT
        6::bigint AS region_id,
        145::bigint AS food_id,
        'KG'::text AS unit
),
     prices AS (
         SELECT
             p.observation_month,
             p.representative_price
         FROM public.regional_food_price p
                  CROSS JOIN selection s
         WHERE p.region_id = s.region_id
           AND p.food_id = s.food_id
           AND p.unit = s.unit
     ),
     bounds AS (
         SELECT
             MIN(observation_month) AS first_month,
             MAX(observation_month) AS last_month
         FROM prices
     )
SELECT
    calendar.month::date AS month,
    p.representative_price AS "foodPrice",
    r.total_rainfall_mm AS "rainfallMm",
    c.total_events AS "conflictEvents",
    e.average_exchange_rate AS "exchangeRate"
FROM selection s
    CROSS JOIN bounds b
    CROSS JOIN LATERAL generate_series(
    b.first_month::timestamp,
    b.last_month::timestamp,
    INTERVAL '1 month'
    ) AS calendar(month)
    LEFT JOIN prices p
ON p.observation_month = calendar.month::date
    LEFT JOIN public.regional_monthly_rainfall r
    ON r.region_id = s.region_id
    AND r.observation_month = calendar.month::date
    LEFT JOIN public.regional_monthly_conflict c
    ON c.region_id = s.region_id
    AND c.observation_month = calendar.month::date
    LEFT JOIN public.regional_monthly_exchange_rate e
    ON e.region_id = s.region_id
    AND e.observation_month = calendar.month::date
ORDER BY calendar.month;
