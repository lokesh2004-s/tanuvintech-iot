// SPDX-FileCopyrightText: Copyright Tanuvintech
// SPDX-License-Identifier: Apache-2.0
import { Observable } from 'rxjs';
export declare function resizeObservable(element: Element, onResize?: () => void): Observable<ResizeObserverEntry[]>;
