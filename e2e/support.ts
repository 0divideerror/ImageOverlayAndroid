import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { setTimeout as delay } from 'node:timers/promises';

export type Scenario = 'default' | 'empty' | 'edited' | 'saved' | 'two-sets' | 'missing-set' | 'missing' | 'invalid' | 'denied';
export interface SavedSet {
  name: string;
  uri: string;
  crop: number[];
  cuts: string;
  index: number;
  overlap: number;
  timestamp: number;
}
export interface State {
  foreground: string;
  uri: string | null;
  crop: number[];
  cuts: string;
  index: number;
  overlap: number;
  opacity: number;
  touchThrough: boolean;
  width: number | null;
  sets: SavedSet[];
  sourceExists: boolean;
  language: string;
  running: boolean;
}

/** Reset only the dedicated emulator's debug package and install a synthetic scenario. */
export function seed(scenario: Scenario = 'default'): void {
  execFileSync('python3', ['fixture.py', '--scenario', scenario], { stdio: 'inherit' });
}

/** Send Back to the real foreground system picker using the dedicated emulator shell. */
export function pickerBack(): void {
  execFileSync('python3', ['fixture.py', '--picker-back'], { stdio: 'inherit' });
}

/** Restart the same debug application without resetting its persisted state. */
export function relaunch(): void {
  execFileSync('python3', ['fixture.py', '--relaunch'], { stdio: 'inherit' });
}

/** Read the debug app's persisted settings and actual service state, independently of the agent. */
export function state(): State {
  return JSON.parse(execFileSync('python3', ['fixture.py', '--state'], { encoding: 'utf8' })) as State;
}

/** Poll disk/service state until it satisfies the acceptance condition; never assert on agent prose. */
export async function waitState(description: string, predicate: (current: State) => boolean): Promise<State> {
  const deadline = Date.now() + 15_000;
  let last = state();
  while (!predicate(last) && Date.now() < deadline) {
    await delay(300);
    last = state();
  }
  assert.ok(predicate(last), description + ': ' + JSON.stringify(last));
  return last;
}

/** Compare the selected source and persisted image editing state (not transient preview zoom). */
export function editing(s: Pick<State, 'uri' | 'crop' | 'cuts' | 'index' | 'overlap'>) {
  return { uri: s.uri, crop: s.crop, cuts: s.cuts, index: s.index, overlap: s.overlap };
}

/** Return the matching record or fail with a descriptive assertion. */
export function named(s: State, name: string): SavedSet {
  const record = s.sets.find(set => set.name === name);
  assert.ok(record, 'Missing saved set ' + name);
  return record;
}
