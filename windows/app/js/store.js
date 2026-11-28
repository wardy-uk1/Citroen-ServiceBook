// My garage: saved cars, kept in the user's app-data folder by the main process.

const host = window.sbHost;

class Store {
  constructor(name, fallback) {
    this.name = name;
    this.value = fallback;
    this.listeners = new Set();
  }
  async load() {
    const v = await host.store.get(this.name);
    if (v != null) this.value = v;
    return this;
  }
  async save(value) {
    this.value = value;
    await host.store.set(this.name, value);
    this.listeners.forEach((fn) => fn(value));
  }
  subscribe(fn) { this.listeners.add(fn); return () => this.listeners.delete(fn); }
}

/** Car: { vin, name, ldp, variantKey, variantLabel, year } */
export class Garage extends Store {
  constructor() { super('garage', []); }
  get cars() { return this.value; }
  byVin(vin) { return this.value.find((c) => c.vin === vin) || null; }
  /** Adds the car, or updates it if that VIN is already saved. */
  put(car) { return this.save([...this.value.filter((c) => c.vin !== car.vin), car]); }
  rename(vin, name) { return this.save(this.value.map((c) => (c.vin === vin ? { ...c, name } : c))); }
  remove(vin) { return this.save(this.value.filter((c) => c.vin !== vin)); }
}

/** Small per-user settings (last VIN typed, etc.). */
export class Settings extends Store {
  constructor() { super('settings', {}); }
  get(k, d = null) { return this.value[k] ?? d; }
  set(k, v) { return this.save({ ...this.value, [k]: v }); }
}
