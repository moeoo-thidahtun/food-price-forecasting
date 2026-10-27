export default function MonitoringFilters({
                                              regions,
                                              foods,
                                              regionId,
                                              foodId,
                                              disabled,
                                              onRegionChange,
                                              onFoodChange,
                                          }) {
    return (
        <section className="card" aria-labelledby="filters-heading">
            <h2 id="filters-heading">Select monitoring data</h2>

            <div className="filters">
                <div className="field">
                    <label htmlFor="region">Region</label>

                    <select
                        id="region"
                        value={regionId}
                        disabled={disabled}
                        onChange={(event) => onRegionChange(event.target.value)}
                    >
                        <option value="">Select a region</option>

                        {regions.map((region) => (
                            <option key={region.regionId} value={region.regionId}>
                                {region.regionName}
                            </option>
                        ))}
                    </select>
                </div>

                <div className="field">
                    <label htmlFor="food">Food</label>

                    <select
                        id="food"
                        value={foodId}
                        disabled={disabled}
                        onChange={(event) => onFoodChange(event.target.value)}
                    >
                        <option value="">Select a food</option>

                        {foods.map((food) => (
                            <option key={food.foodId} value={food.foodId}>
                                {food.foodName}
                            </option>
                        ))}
                    </select>
                </div>
            </div>
        </section>
    );
}
