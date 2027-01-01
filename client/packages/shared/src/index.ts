/**
 * @nimbus/shared
 *
 * Shared types, protocols and utilities for Nimbus client and server
 */

// Types
export * from './types';
export type { MapMarker } from './generated/dto/MapMarker';

// Network
export * from './network';

// Validators
export * from './validators';

// Utils
export * from './utils';

// Constants
export * from './constants';

// Configs
export * from './configs';

// Errors
export * from './errors';

// Logger
export * from './logger';

// Scrawl
export * from './scrawl';

export const SHARED_VERSION = '2.0.0';
