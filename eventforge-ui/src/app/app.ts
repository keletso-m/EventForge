import { Component } from '@angular/core';
import { EventForm } from './components/event-form/event-form';
import { EventList } from './components/event-list/event-list';

@Component({
  selector: 'app-root',
  imports: [EventForm, EventList],
  templateUrl: './app.html',
  styleUrl: './app.scss',
})
export class App {}
