import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

export type EventStatus = 'PENDING' | 'PROCESSING' | 'COMPLETED' | 'RETRYING' | 'FAILED';

export interface EventRecord {
  id: string;
  type: string;
  payload: unknown;
  status: EventStatus;
  attemptCount: number;
  createdAt: string;
}

@Injectable({ providedIn: 'root' })
export class EventApi {
  private http = inject(HttpClient);
  private baseUrl = 'http://localhost:8081/events';

  getEvents(): Observable<EventRecord[]> {
    return this.http.get<EventRecord[]>(this.baseUrl);
  }

  getEvent(id: string): Observable<EventRecord> {
    return this.http.get<EventRecord>(`${this.baseUrl}/${id}`);
  }

  createEvent(type: string, payload: unknown): Observable<EventRecord> {
    return this.http.post<EventRecord>(this.baseUrl, { type, payload });
  }
}
