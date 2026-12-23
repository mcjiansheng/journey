import React, { useEffect, useRef } from 'react';
import SelectionTrack from './SelectionTrack.jsx';
import { reducedMotion } from '../usePageNavigation.js';

// Jumps between the cities of one trip. The chosen city is also where places are searched;
// '' stands for all of them.
export default function MapCitySwitch({ cities, value, disabled, onChange }) {
  const scroller = useRef(null);
  useEffect(() => {
    const row = scroller.current,
      chosen = row.querySelector('.selected');
    if (!chosen) return;
    row.scrollTo({
      left: chosen.offsetLeft - (row.clientWidth - chosen.offsetWidth) / 2,
      behavior: reducedMotion() ? 'instant' : 'smooth',
    });
  }, [value]);
  return (
    <div ref={scroller} className="map-city-switch" role="group" aria-label="切换城市">
      <SelectionTrack className="map-city-track" activeKey={value}>
        {['', ...cities].map((city) => (
          <button
            key={city}
            type="button"
            className={city === value ? 'selected' : ''}
            aria-pressed={city === value}
            disabled={disabled}
            onClick={() => onChange(city)}
          >
            <span>{city || '全部'}</span>
          </button>
        ))}
      </SelectionTrack>
    </div>
  );
}
