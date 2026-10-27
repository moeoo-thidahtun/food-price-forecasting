import {
    formatMonth,
    formatNumber,
} from "../utils/formatters";

const RECORDS_PER_PAGE = 12;

export default function MonitoringTable({
                                            data,
                                            page,
                                            onPageChange,
                                        }) {
    // Sort a copy so the chart's chronological data is not modified.
    const newestFirst = [...data].sort(
        (a, b) =>
            b.month.localeCompare(a.month) ||
            a.unit.localeCompare(b.unit),
    );

    const totalPages = Math.max(
        1,
        Math.ceil(newestFirst.length / RECORDS_PER_PAGE),
    );

    const currentPage = Math.max(1, Math.min(page, totalPages));

    const startIndex = (currentPage - 1) * RECORDS_PER_PAGE;

    const visibleRows = newestFirst.slice(
        startIndex,
        startIndex + RECORDS_PER_PAGE,
    );

    return (
        <section className="card" aria-labelledby="table-heading">
            <h2 id="table-heading">Monthly Monitoring Records</h2>

            <div className="table-container">
                <table>
                    <caption className="visually-hidden">
                        Monthly regional representative prices and spike status,
                        newest records first
                    </caption>

                    <thead>
                    <tr>
                        <th scope="col">Month</th>

                        <th scope="col" className="numeric">
                            Representative Price (MMK)
                        </th>

                        <th scope="col">Unit</th>

                        <th scope="col">Spike Status</th>
                    </tr>
                    </thead>

                    <tbody>
                    {visibleRows.map((row) => (
                        <tr
                            key={`${row.month}-${row.unit}`}
                            className={row.spike ? "spike-row" : ""}
                        >
                            <th scope="row">{formatMonth(row.month)}</th>

                            <td className="numeric">
                                {formatNumber(row.representativePrice)}
                            </td>

                            <td>{row.unit}</td>

                            <td>
                  <span
                      className={`status-badge ${
                          row.spike ? "status-spike" : "status-normal"
                      }`}
                  >
                    {row.spike ? "Spike" : "Normal"}
                  </span>
                            </td>
                        </tr>
                    ))}
                    </tbody>
                </table>
            </div>

            <nav
                className="pagination"
                aria-label="Monitoring table pagination"
            >
                <button
                    type="button"
                    disabled={currentPage === 1}
                    onClick={() => onPageChange(currentPage - 1)}
                >
                    Previous
                </button>

                <span aria-live="polite" aria-atomic="true">
          Page {currentPage} of {totalPages}
        </span>

                <button
                    type="button"
                    disabled={currentPage === totalPages}
                    onClick={() => onPageChange(currentPage + 1)}
                >
                    Next
                </button>
            </nav>
        </section>
    );
}
