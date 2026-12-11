import { TestBed } from '@angular/core/testing';
import { provideHttpClient, withXhr } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { firstValueFrom } from 'rxjs';
import { ConfigService } from '@app/services/config.service';
import { SalesPeriodCutReport } from '../models/sales-report.models';
import { SalesReportService } from './sales-report.service';

const COMPANY_ID = 'c0a80101-0000-4000-8000-000000000001';

/**
 * The read behind the sales cut (`S9` of `odd/tasks/sales-report-period-cut.md`).
 *
 * Two things are contract, not convenience: the range travels as `from`/`to` only when it carries a value
 * (an absent bound is an open end, never a blank), and the payload is exposed as it arrived — the service
 * does not add a bucket, a total or an average.
 */
describe('SalesReportService', () => {
  let service: SalesReportService;
  let httpMock: HttpTestingController;

  const baseUrl = `http://localhost:9000/api/companies/${COMPANY_ID}/sales-reports/period-cut`;

  const report: SalesPeriodCutReport = {
    companyId: COMPANY_ID,
    from: '2026-12-01',
    to: '2026-12-07',
    buckets: [],
    totals: [],
    ordersNotCompleted: [{ status: 'PENDING', count: 5 }],
    paymentsWithoutCompletedOrder: [],
  };

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr()),
        provideHttpClientTesting(),
        SalesReportService,
        { provide: ConfigService, useValue: { apiUrl: 'http://localhost:9000/api' } },
      ],
    });
    service = TestBed.inject(SalesReportService);
    httpMock = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    httpMock.verify();
  });

  it('should read the company period cut with the two bounds', async () => {
    const promise = firstValueFrom(
      service.getPeriodCut(COMPANY_ID, { from: '2026-12-01', to: '2026-12-07' }),
    );

    const req = httpMock.expectOne((request) => request.url === baseUrl);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.get('from')).toBe('2026-12-01');
    expect(req.request.params.get('to')).toBe('2026-12-07');

    req.flush(report);
    await promise;
  });

  it('should omit a blank bound so the range keeps its open end', async () => {
    const promise = firstValueFrom(service.getPeriodCut(COMPANY_ID, { from: '  ', to: '' }));

    const req = httpMock.expectOne((request) => request.url === baseUrl);
    expect(req.request.params.keys()).toEqual([]);

    req.flush({ ...report, from: null, to: null });
    await promise;
  });

  it('should trim the bound it sends', async () => {
    const promise = firstValueFrom(service.getPeriodCut(COMPANY_ID, { from: '  2026-12-01  ' }));

    const req = httpMock.expectOne((request) => request.url === baseUrl);
    expect(req.request.params.get('from')).toBe('2026-12-01');

    req.flush(report);
    await promise;
  });

  it('should expose the report that was read and clear loading when the read settles', async () => {
    const promise = firstValueFrom(service.getPeriodCut(COMPANY_ID));

    expect(service.loading()).toBe(true);

    const req = httpMock.expectOne((request) => request.url === baseUrl);
    req.flush(report);
    await promise;

    expect(service.report()).toEqual(report);
    expect(service.loading()).toBe(false);
    expect(service.error()).toBeNull();
  });

  it('should expose the error, clear loading and rethrow when the read fails', async () => {
    const promise = firstValueFrom(service.getPeriodCut(COMPANY_ID));

    const req = httpMock.expectOne((request) => request.url === baseUrl);
    req.flush({ message: 'boom' }, { status: 500, statusText: 'Server Error' });

    await expect(promise).rejects.toBeTruthy();
    expect(service.error()).toBeTruthy();
    expect(service.loading()).toBe(false);
  });
});
