import { Injectable, inject } from '@angular/core';
import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { CatalogVersionDto, PublishedProductDto } from '@frontend/shared-models';

@Injectable({ providedIn: 'root' })
export class CatalogVersionService {
  private readonly http = inject(HttpClient);
  private readonly basePath = '/api/v1/catalog';

  publish(): Observable<CatalogVersionDto> {
    return this.http.post<CatalogVersionDto>(`${this.basePath}/publish`, {});
  }

  getLatest(): Observable<CatalogVersionDto> {
    return this.http.get<CatalogVersionDto>(`${this.basePath}/versions/latest`);
  }

  getVersion(versionId: string): Observable<CatalogVersionDto> {
    return this.http.get<CatalogVersionDto>(`${this.basePath}/versions/${encodeURIComponent(versionId)}`);
  }

  getVersionProducts(versionId: string): Observable<PublishedProductDto[]> {
    return this.http.get<PublishedProductDto[]>(`${this.basePath}/versions/${encodeURIComponent(versionId)}/products`);
  }

  getLatestProducts(): Observable<PublishedProductDto[]> {
    return this.http.get<PublishedProductDto[]>(`${this.basePath}/versions/latest/products`);
  }
}
