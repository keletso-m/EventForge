import { Component, inject, signal } from '@angular/core';
import { DatePipe } from '@angular/common';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, of, switchMap, timer } from 'rxjs';
import { EventApi, EventRecord } from '../../services/event';

@Component({
  selector: 'app-event-list',
  imports: [DatePipe],
  templateUrl: './event-list.html',
  styleUrl: './event-list.scss',
})
export class EventList {
  private api = inject(EventApi);
  events = signal<EventRecord[]>([]);
  error = signal(false);

  constructor() {
    timer(0, 2000)
      .pipe(
        switchMap(() =>
          this.api.getEvents().pipe(
            catchError(() => {
              this.error.set(true);
              return of(null);
            }),
          ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((events) => {
        if (!events) return;
        this.error.set(false);
        this.events.set([...events].sort((a, b) => Date.parse(b.createdAt) - Date.parse(a.createdAt)));
      });
  }
}
