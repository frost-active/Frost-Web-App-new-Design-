import assert from 'node:assert/strict';
import test, { afterEach } from 'node:test';
import React, { createElement } from 'react';
import { JSDOM } from 'jsdom';

const dom = new JSDOM('<!doctype html><html><body></body></html>', { url: 'http://localhost/' });
globalThis.window = dom.window;
globalThis.document = dom.window.document;
globalThis.HTMLElement = dom.window.HTMLElement;
globalThis.CustomEvent = dom.window.CustomEvent;
globalThis.React = React;
globalThis.IS_REACT_ACT_ENVIRONMENT = true;
Object.defineProperty(globalThis, 'navigator', { configurable: true, value: dom.window.navigator });

const { cleanup, fireEvent, render, screen } = await import('@testing-library/react');
const { default: FirstUseGuide, shouldOfferGuide } = await import('../src/components/FirstUseGuide.tsx');
afterEach(() => { cleanup(); dom.window.localStorage.clear(); dom.reconfigure({ url: 'http://localhost/' }); });

const click = (name) => fireEvent.click(screen.getByRole('button', { name }));

test('the guide is for a first use, and the QR address always opens it', () => {
  assert.equal(shouldOfferGuide('u1', false), true);
  assert.equal(shouldOfferGuide('u1', true), false);
  dom.window.localStorage.setItem('frost-guide-done:u1', '1');
  assert.equal(shouldOfferGuide('u1', false), false);
  dom.reconfigure({ url: 'http://localhost/start' });
  assert.equal(shouldOfferGuide('u1', true), true);
});

test('skip the screens, connect, choose habits and send them', () => {
  const events = [];
  const added = [];
  let done = 0;
  ['frost-connect-request', 'frost-sync-request'].forEach((name) => dom.window.addEventListener(name, () => events.push(name)));
  const props = { uid: 'u1', connected: false, onAddHabits: (names) => added.push(names), onDone: () => { done += 1; } };
  const view = render(createElement(FirstUseGuide, props));

  click('Skip');
  screen.getByRole('heading', { name: 'Connect to Aura' });
  click('Connect');
  view.rerender(createElement(FirstUseGuide, { ...props, connected: true }));
  screen.getByText('Successfully connected');
  click('Next');
  fireEvent.click(screen.getByLabelText('Walk'));
  click('Add habits');
  assert.deepEqual(added, [['Hydration', 'Walk']]);
  click('Send to Aura');
  assert.deepEqual(events, ['frost-connect-request', 'frost-sync-request']);
  assert.equal(done, 1);
  assert.equal(shouldOfferGuide('u1', false), false);
});

test('setting up later closes the guide for good', () => {
  let done = 0;
  render(createElement(FirstUseGuide, { uid: 'u1', connected: false, onAddHabits: () => assert.fail(), onDone: () => { done += 1; } }));
  click('Next'); click('Next'); click('Next');
  click('Set up later');
  assert.equal(done, 1);
  assert.equal(shouldOfferGuide('u1', false), false);
});
