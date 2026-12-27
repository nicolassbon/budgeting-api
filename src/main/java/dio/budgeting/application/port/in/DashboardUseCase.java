package dio.budgeting.application.port.in;

import dio.budgeting.application.output.DashboardSummaryResponse;

public interface DashboardUseCase {
    DashboardSummaryResponse currentMonthSummary(String timeZoneHeader);
}
