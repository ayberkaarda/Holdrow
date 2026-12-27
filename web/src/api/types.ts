import type { components } from './schema';

type Schemas = components['schemas'];

export type Event = Schemas['Event'];
export type Hold = Schemas['Hold'];
export type Place = Schemas['Place'];
export type Purchase = Schemas['Purchase'];
export type Availability = Schemas['Availability'];
export type Seat = Schemas['Seat'];
