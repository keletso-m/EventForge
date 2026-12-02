import { Component, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { EventApi } from '../../services/event';

@Component({
  selector: 'app-event-form',
  imports: [FormsModule],
  templateUrl: './event-form.html',
  styleUrl: './event-form.scss',
})
export class EventForm {
  private api = inject(EventApi);
  types = ['order.created', 'order.shipped', 'user.signup', 'test.failure'];
  type = 'order.created';
  payloadText = '{"orderId": "1234"}';
  error = signal('');

  submit() {
    let payload: unknown;
    try {
      payload = JSON.parse(this.payloadText);
    } catch {
      this.error.set('Payload is not valid JSON');
      return;
    }
    this.error.set('');
    this.api.createEvent(this.type, payload).subscribe({
      error: () => this.error.set('Failed to submit event'),
    });
  }
}
